package com.github.avbox.osc.sync;

import android.app.*;
import android.content.Context;
import android.net.*;
import android.net.nsd.*;
import android.os.*;
import android.util.AtomicFile;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** One trusted peer. No boot receiver, background service, cloud relay or account. */
public final class LanAuto implements Application.ActivityLifecycleCallbacks {
    public interface LibraryFactory { LanPair.Library open() throws Exception; }
    private static final String TYPE="_cattvsync._tcp.";
    private static volatile LanAuto instance;
    private final Application app;
    private final LibraryFactory factory;
    private final boolean tv;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Set<Activity> visible=Collections.newSetFromMap(new WeakHashMap<>());
    private final ScheduledThreadPoolExecutor worker=new ScheduledThreadPoolExecutor(1);
    private volatile LanPair peer;
    private volatile Socket active;
    private volatile ServerSocket server;
    private volatile boolean foreground;
    private ScheduledFuture<?> future;
    private volatile int epoch;
    private volatile long success;
    public static long lastSync(){return instance==null?0:instance.success;}
    private volatile InetAddress hint;
    private volatile int hintPort;
    private final AtomicFile file;
    private final NsdManager nsd;
    private NsdManager.RegistrationListener advertised;
    private NsdManager.DiscoveryListener scanning;
    private long lastDiscovery;
    private LanAuto(Application app,boolean tv,LibraryFactory factory){
        this.app=app;this.tv=tv;this.factory=factory;
        nsd=(NsdManager)app.getSystemService(Context.NSD_SERVICE);
        file=new AtomicFile(new File(app.getNoBackupFilesDir(),"cattv-pair-v2"));
        worker.setRemoveOnCancelPolicy(true);
        app.registerActivityLifecycleCallbacks(this);
        worker.execute(()->{
            synchronized(this){
                if(peer!=null||epoch!=0)return;
                try{peer=LanPair.parse(new String(file.readFully(),StandardCharsets.US_ASCII));}
                catch(Exception ignored){}
                schedule(500);
            }
        });
    }
    public static synchronized void install(Activity a,boolean tv,LibraryFactory factory){
        if(instance==null)instance=new LanAuto(a.getApplication(),tv,factory);
        instance.onActivityStarted(a);
    }
    public static boolean linked(){return instance!=null&&instance.peer!=null;}
    public static String address(){LanPair p=instance==null?null:instance.peer;return p==null?"":p.address();}
    public static void trigger(){if(instance!=null)instance.schedule(800);}
    public static void save(LanPair pair)throws IOException{
        if(instance==null||pair==null||pair.binding())throw new IOException();
        instance.replace(pair);
    }
    public static void forget(){if(instance!=null)instance.replaceLocal();}
    private synchronized void replaceLocal(){
        try{replace(null);}catch(IOException ignored){}
    }
    private synchronized void replace(LanPair next)throws IOException{
        if(next==null)file.delete();
        else{
            FileOutputStream out=file.startWrite();
            try{out.write(next.qr().getBytes(StandardCharsets.US_ASCII));file.finishWrite(out);}
            catch(IOException e){file.failWrite(out);throw e;}
        }
        LanArt.clear();LanSettings.clear();
        if(peer!=null) LanMirror.clear(app,peer.service());
        peer=next;success=0;hint=null;hintPort=0;lastDiscovery=0;stop();schedule(1200);
    }
    private static void close(Closeable c){if(c!=null)try{c.close();}catch(IOException ignored){}}
    private synchronized void stop(){
        epoch++;
        if(future!=null)future.cancel(false);
        close(active);close(server);
        main.post(this::clearDiscovery);
    }
    private synchronized void schedule(long ms){
        if(peer==null||!foreground)return;
        if(future!=null&&!future.isDone()){
            if(future.getDelay(TimeUnit.MILLISECONDS)<=ms)return;
            future.cancel(false);
        }
        int generation=epoch;
        future=worker.schedule(()->tick(generation),ms,TimeUnit.MILLISECONDS);
    }
    private boolean valid(int id){return foreground&&peer!=null&&id==epoch;}
    private void tick(int id){
        synchronized(this){if(!valid(id))return;future=null;}
        try{
            ConnectivityManager cm=(ConnectivityManager)app.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network net=cm.getActiveNetwork();
            NetworkCapabilities caps=cm.getNetworkCapabilities(net);
            if(caps==null||caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                ||!(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)))return;
            LinkProperties properties=cm.getLinkProperties(net);
            if(properties==null)return;
            for(LinkAddress link:properties.getLinkAddresses()){
                InetAddress ip=link.getAddress();
                if(!(ip instanceof Inet4Address)||!ip.isSiteLocalAddress())continue;
                if(tv)listen(id,link);else call(id,net,link);
                break;
            }
        }catch(Exception ignored){}
        finally{if(valid(id))schedule(tv?2500:30000);}
    }
    static boolean local(LinkAddress link,InetAddress remote){
        if(!(remote instanceof Inet4Address)||!remote.isSiteLocalAddress())return false;
        int bits=link.getPrefixLength();
        if(bits<1||bits>32)return false;
        byte[] a=link.getAddress().getAddress(),b=remote.getAddress();
        for(int i=0;i<bits;i++)if(((a[i/8]^b[i/8])&(128>>(i%8)))!=0)return false;
        return true;
    }
    private void call(int id,Network net,LinkAddress link)throws Exception{
        LanPair saved=peer;
        InetAddress target=hint!=null?hint:InetAddress.getByName(saved.address());
        int port=hintPort>0?hintPort:saved.port();
        boolean reached=false;
        try(Socket socket=net.getSocketFactory().createSocket()){
            active=socket;
            if(!valid(id)||!local(link,target))return;
            LanPair.Library library=factory.open();
            socket.connect(new InetSocketAddress(target,port),1800);
            if(!valid(id))return;
            saved.at(target,port).connect(socket,new LanMirror(app,saved.service(),library,()->valid(id)));
            if(valid(id))success=System.currentTimeMillis();
            reached=true;
        }finally{
            active=null;
            if(!reached&&valid(id)){hint=null;hintPort=0;main.post(()->discover(id,saved.service()));}
        }
    }
    private void listen(int id,LinkAddress link)throws Exception{
        InetAddress ip=link.getAddress();
        LanPair saved=peer;
        try(ServerSocket listener=new ServerSocket()){
            server=listener;
            listener.setReuseAddress(true);
            try{listener.bind(new InetSocketAddress(ip,saved.port()),2);}
            catch(BindException busy){listener.bind(new InetSocketAddress(ip,0),2);}
            listener.setSoTimeout(5000);
            main.post(()->advertise(id,saved.service(),listener.getLocalPort()));
            while(valid(id)){
                try(Socket socket=listener.accept()){
                    active=socket;
                    if(!valid(id)||!local(link,socket.getInetAddress()))continue;
                    saved.serve(socket,new LanMirror(app,saved.service(),factory.open(),()->valid(id)),()->{if(!valid(id))throw new IllegalStateException();});
                    if(valid(id))success=System.currentTimeMillis();
                }catch(SocketTimeoutException timeout){
                    if(NetworkInterface.getByInetAddress(ip)==null)break;
                }catch(Exception ignored){if(listener.isClosed())break;}
                finally{active=null;}
            }
        }finally{server=null;main.post(this::clearDiscovery);}
    }
    private void clearDiscovery(){
        try{if(advertised!=null)nsd.unregisterService(advertised);}catch(Exception ignored){}
        advertised=null;
        try{if(scanning!=null)nsd.stopServiceDiscovery(scanning);}catch(Exception ignored){}
        scanning=null;
    }
    private void advertise(int id,String name,int port){
        if(!valid(id)||nsd==null||port<1024)return;
        clearDiscovery();
        NsdServiceInfo info=new NsdServiceInfo();
        info.setServiceType(TYPE);info.setServiceName(name);info.setPort(port);
        advertised=new NsdManager.RegistrationListener(){
            public void onRegistrationFailed(NsdServiceInfo s,int code){}
            public void onUnregistrationFailed(NsdServiceInfo s,int code){}
            public void onServiceRegistered(NsdServiceInfo s){}
            public void onServiceUnregistered(NsdServiceInfo s){}
        };
        try{nsd.registerService(info,NsdManager.PROTOCOL_DNS_SD,advertised);}catch(Exception ignored){}
    }
    private void discover(int id,String name){
        long now=SystemClock.elapsedRealtime();
        if(!valid(id)||nsd==null||scanning!=null||(lastDiscovery>0&&now-lastDiscovery<12000))return;
        lastDiscovery=now;
        scanning=new NsdManager.DiscoveryListener(){
            public void onDiscoveryStarted(String t){}
            public void onDiscoveryStopped(String t){}
            public void onStartDiscoveryFailed(String t,int c){}
            public void onStopDiscoveryFailed(String t,int c){}
            public void onServiceLost(NsdServiceInfo s){}
            public void onServiceFound(NsdServiceInfo s){
                if(!valid(id)||!name.equals(s.getServiceName()))return;
                try{nsd.resolveService(s,new NsdManager.ResolveListener(){
                    public void onResolveFailed(NsdServiceInfo r,int c){}
                    public void onServiceResolved(NsdServiceInfo r){
                        main.post(()->{
                            if(!valid(id)||r.getHost()==null||r.getPort()<1024||r.getPort()>65535)return;
                            hint=r.getHost();hintPort=r.getPort();
                            clearDiscovery();schedule(100);
                        });
                    }
                });}catch(Exception ignored){}
            }
        };
        try{nsd.discoverServices(TYPE,NsdManager.PROTOCOL_DNS_SD,scanning);}
        catch(Exception ignored){clearDiscovery();}
        main.postDelayed(()->{if(valid(id))clearDiscovery();},6500);
    }
    public void onActivityStarted(Activity a){
        visible.add(a);
        if(!foreground){foreground=true;schedule(900);}
    }
    public void onActivityStopped(Activity a){
        visible.remove(a);
        if(visible.isEmpty())main.postDelayed(()->{
            if(visible.isEmpty()&&foreground){foreground=false;stop();}
        },1500);
    }
    public void onActivityDestroyed(Activity a){onActivityStopped(a);}
    public void onActivityResumed(Activity a){if(!tv)schedule(1250);}
    public void onActivityCreated(Activity a,Bundle b){}
    public void onActivityPaused(Activity a){}
    public void onActivitySaveInstanceState(Activity a,Bundle b){}
}

package com.github.avbox.osc.sync;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Set;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class LanPair {
    private static final String PREFIX = "cattv://sync/v1/";
    private static final int LIMIT = 8 * 1024 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String BIND = "cattv://sync/v2/";
    private boolean binding;
    private LanPair remembered;
    public boolean binding(){return binding;}
    public LanPair remember(){binding=true;return this;}
    public LanPair remembered(){return remembered;}
    public int port(){return port;}
    public LanPair at(InetAddress ip,int endpoint) throws IOException{
        if(!(ip instanceof Inet4Address)||!ip.isSiteLocalAddress()||endpoint<1024||endpoint>65535)throw new IOException();
        return new LanPair(ip,endpoint,secret);
    }
    String service(){return "CatTV-"+source("https://"+hex(secret)).substring(8,24);}
    private final InetAddress host;
    private final int port;
    private final byte[] secret;

    private LanPair(InetAddress host, int port, byte[] secret) {
        this.host = host;
        this.port = port;
        this.secret = secret;
    }

    private static byte[] random(int count) {
        byte[] bytes = new byte[count];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static String hex(byte[] bytes) {
        char[] chars = "0123456789abcdef".toCharArray();
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(chars[(b & 255) >>> 4]).append(chars[b & 15]);
        return out.toString();
    }

    public static String source(String url) {
        if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) return "";
        try {
            String digest = hex(MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8)));
            return "https://" + digest.substring(0, 32) + "." + digest.substring(32) + ".invalid/";
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static LanPair create(ServerSocket socket) {
        if (!socket.isBound() || socket.isClosed()) throw new IllegalArgumentException();
        return new LanPair(socket.getInetAddress(), socket.getLocalPort(), random(32));
    }

    public String qr() {
        return (binding ? BIND : PREFIX) + address() + "/" + port + "/" + hex(secret);
    }

    public String address() { return host.getHostAddress(); }

    public static LanPair parse(String code) throws IOException {
        boolean bind=code!=null&&code.startsWith(BIND);
        if(bind)code=PREFIX+code.substring(BIND.length());
        if (code == null || code.length() > 128 || !code.startsWith(PREFIX)) throw new IOException();
        String[] parts = code.substring(PREFIX.length()).split("/", -1);
        if (parts.length != 3 || !parts[1].matches("[1-9][0-9]{0,4}") || !parts[2].matches("[0-9a-f]{64}"))
            throw new IOException();
        int port = Integer.parseInt(parts[1]);
        String[] values = parts[0].split("\\.", -1);
        if (values.length != 4 || port < 1024 || port > 65535) throw new IOException();
        byte[] ip = new byte[4];
        for (int i = 0; i < ip.length; i++) {
            if (!values[i].matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(values[i]) > 255)
                throw new IOException();
            ip[i] = (byte) Integer.parseInt(values[i]);
        }
        InetAddress address = InetAddress.getByAddress(ip);
        if (!address.isSiteLocalAddress()) throw new IOException();
        byte[] key = new byte[32];
        for (int i = 0; i < key.length; i++)
            key[i] = (byte) Integer.parseInt(parts[2].substring(2 * i, 2 * i + 2), 16);
        LanPair pair=new LanPair(address, port, key);pair.binding=bind;return pair;
    }

    public interface Library {
        Set<String> sources() throws Exception;
        JSONArray exportRows() throws Exception;
        JSONArray watchRows() throws Exception;
        int merge(JSONArray rows, JSONArray watch) throws Exception;
    }

    public static final class Result {
        public final int shared, imported, remoteImported, available;
        Result(int shared, int imported, int remoteImported, int available) {
            this.available = available;
            this.shared = shared;
            this.imported = imported;
            this.remoteImported = remoteImported;
        }
    }

    private static Set<String> sources(JSONArray input) throws Exception {
        Set<String> ids = new HashSet<>();
        if (input.length() > 1024) throw new IOException();
        for (int i = 0; i < input.length(); i++) {
            String value = input.getString(i);
            if (!value.matches("https://[0-9a-f]{32}\\.[0-9a-f]{32}\\.invalid/")) throw new IOException();
            ids.add(value);
        }
        return ids;
    }

    private static JSONArray filter(JSONArray rows, Set<String> scope) throws Exception {
        JSONArray output = new JSONArray();
        if (rows.length() > 30000) throw new IOException();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            String type = row.getString("recordType");
            if (!("history".equals(type) || "favorites".equals(type) || "progress".equals(type)))
                throw new IOException();
            if (scope.contains(row.getJSONObject("payload").getString("url"))) output.put(row);
        }
        return output;
    }

    private static JSONArray outgoing(Library local, Set<String> scope) throws Exception {
        JSONArray exact = scope.isEmpty() ? new JSONArray() : filter(local.exportRows(), scope);
        JSONArray out = new JSONArray().put(exact).put(RemoteWatch.clean(local.watchRows()));
        if(local instanceof LanMirror)out.put(((LanMirror)local).prepare(scope,exact));
        return out;
    }

    private static int accept(Library local, JSONArray data, JSONArray rows, JSONArray watch)throws Exception {
        if(local instanceof LanMirror)return ((LanMirror)local).apply(rows,watch,data.getJSONObject(2));
        return local.merge(rows,watch);
    }

    private final class Channel {
        final DataInputStream in;
        final DataOutputStream out;
        final byte[] serverNonce = new byte[16];
        final byte[] phoneNonce = new byte[16];

        Channel(Socket socket, boolean phone) throws Exception {
            socket.setSoTimeout(phone ? 30000 : 5000);
            in = new DataInputStream(socket.getInputStream());
            out = new DataOutputStream(socket.getOutputStream());
            if (phone) {
                in.readFully(serverNonce);
                RANDOM.nextBytes(phoneNonce);
                out.write(phoneNonce);
            } else {
                RANDOM.nextBytes(serverNonce);
                out.write(serverNonce);
                in.readFully(phoneNonce);
            }
        }

        Cipher cipher(int mode, int step, byte[] iv) throws Exception {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(secret, "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD((binding?BIND:PREFIX).getBytes(StandardCharsets.US_ASCII));
            cipher.updateAAD(serverNonce);
            cipher.updateAAD(phoneNonce);
            cipher.updateAAD(new byte[] {(byte) step});
            return cipher;
        }

        void send(int step, JSONArray data) throws Exception {
            byte[] plain = data.toString().getBytes(StandardCharsets.UTF_8);
            if (plain.length > LIMIT) throw new IOException();
            byte[] iv = random(12);
            byte[] body = cipher(Cipher.ENCRYPT_MODE, step, iv).doFinal(plain);
            out.writeInt(body.length);
            out.write(iv);
            out.write(body);
            out.flush();
        }

        JSONArray read(int step) throws Exception {
            int length = in.readInt();
            if (length < 18 || length > (step < 3 ? 100000 : LIMIT) + 16) throw new IOException();
            byte[] iv = new byte[12];
            byte[] body = new byte[length];
            in.readFully(iv);
            in.readFully(body);
            byte[] plain = cipher(Cipher.DECRYPT_MODE, step, iv).doFinal(body);
            return new JSONArray(new String(plain, StandardCharsets.UTF_8));
        }
    }

    public Result connect(Socket socket, Library local) throws Exception {
        if(!socket.isConnected())socket.connect(new InetSocketAddress(host, port), 5000);
        Channel channel = new Channel(socket, true);
        Set<String> scope = new HashSet<>(local.sources());
        channel.send(1, new JSONArray(scope));
        scope.retainAll(sources(channel.read(2)));
        channel.send(3, outgoing(local, scope));
        JSONArray data = channel.read(4);
        JSONArray watch = RemoteWatch.clean(data.getJSONArray(1));
        int count = accept(local,data,filter(data.getJSONArray(0), scope), watch);
        channel.send(5, new JSONArray().put(count));
        JSONArray ack=channel.read(6);
        if(binding){
            LanPair next=parse(ack.getString(1));
            if(next.binding||!next.host.equals(host))throw new IOException();
            remembered=next;
        }
        return new Result(scope.size(), count, ack.getInt(0), watch.length());
    }

    public Result serve(Socket socket, Library local, Runnable authenticated) throws Exception {
        socket.setSoTimeout(5000);
        Channel channel = new Channel(socket, false);
        Set<String> scope = sources(channel.read(1));
        authenticated.run();
        scope.retainAll(local.sources());
        channel.send(2, new JSONArray(scope));
        socket.setSoTimeout(30000);
        JSONArray data = channel.read(3);
        JSONArray rows = filter(data.getJSONArray(0), scope);
        JSONArray watch = RemoteWatch.clean(data.getJSONArray(1));
        channel.send(4, outgoing(local, scope));
        int other = channel.read(5).getInt(0);
        int count = accept(local,data,rows,watch);
        JSONArray ack=new JSONArray().put(count);
        LanPair next=binding?new LanPair(host,port,random(32)):null;
        if(next!=null)ack.put(next.qr());
        channel.send(6,ack);
        remembered=next;
        return new Result(scope.size(), count, other, watch.length());
    }
}

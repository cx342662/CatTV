package com.github.avbox.osc.runtime.node

import android.app.Service
import android.content.*
import android.os.*
import com.github.avbox.osc.BuildConfig
import com.github.avbox.osc.util.AppContextHolder
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID
import java.util.zip.ZipInputStream

internal object LogVar {
    private val guard = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var idle: Job? = null
    private var binding: ServiceConnection? = null
    private var session: String? = null
    enum class Status { IDLE, MISSING, STARTING, RUNNING, FAILED }
    private val state = kotlinx.coroutines.flow.MutableStateFlow(Status.IDLE)
    val status: kotlinx.coroutines.flow.StateFlow<Status> = state
    private fun prefs(c:Context) = c.getSharedPreferences("logvar",Context.MODE_PRIVATE)
    val supported: Boolean
        get() = Build.VERSION.SDK_INT >= 24 && android.os.Process.is64Bit() && "arm64-v8a" in Build.SUPPORTED_64_BIT_ABIS
    fun enabled(c:Context) = supported && prefs(c).getBoolean("enabled",true)
    fun setEnabled(c:Context, value:Boolean) {
        prefs(c).edit().putBoolean("enabled",value).apply()
        if(!value) scope.launch { guard.withLock { if(!enabled(c)) close(c.applicationContext) } }
    }
    private fun close(c:Context) {
        binding?.let { runCatching { c.unbindService(it) } }
        binding=null
        session=null
        state.value=Status.IDLE
    }

    suspend fun endpoint():String? = withContext(Dispatchers.IO) {
        val c=AppContextHolder.context()?.applicationContext ?: return@withContext null
        guard.withLock {
            if(!enabled(c)) return@withLock null
            if(!BuildConfig.BUNDLED_NODE && runCatching { NodePackage.active(c) }.getOrNull()==null) {
                state.value=Status.MISSING
                return@withLock null
            }
            try {
                val key=session ?: UUID.randomUUID().toString().replace("-","")
                if(binding==null) {
                    state.value=Status.STARTING
                    val connection=object:ServiceConnection {
                        override fun onServiceConnected(name:ComponentName,binder:IBinder) = Unit
                        override fun onServiceDisconnected(name:ComponentName) {
                            scope.launch { guard.withLock { if(session==key) close(c) } }
                        }
                    }
                    check(c.bindService(Intent(c,LogVarService::class.java).putExtra("session",key),connection,Context.BIND_AUTO_CREATE))
                    binding=connection
                    session=key
                }
                idle?.cancel()
                idle=scope.launch {
                    delay(600000)
                    guard.withLock { if(session==key) close(c) }
                }
                val ready=File(LogVarService.home(c),"$key.ready")
                val port=withTimeoutOrNull(6500L){
                    while(!ready.isFile) delay(60)
                    ready.readText().toInt()
                }
                check(port!=null && port in 1024..65535)
                state.value=Status.RUNNING
                "http://127.0.0.1:$port/$key"
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) {
                close(c)
                state.value=Status.FAILED
                null
            }
        }
    }
}

class LogVarService:Service(){
    companion object {
        fun home(c:Context)=File(c.noBackupFilesDir,"logvar-1.21.3-r3")
    }
    override fun onBind(intent:Intent):IBinder {
        val key=requireNotNull(intent.getStringExtra("session"))
        require(key.matches(Regex("[0-9a-f]{32}")))
        Thread({
            try {
                val root=home(this)
                val marker=File(root,"installed")
                if(!marker.isFile){
                    check(root.isDirectory || root.mkdirs())
                    assets.open("logvar.zip").use { stream ->
                        ZipInputStream(stream.buffered()).use { zip ->
                            var total=0L
                            var count=0
                            while(true){
                                val entry=zip.nextEntry ?: break
                                val target=File(root,entry.name).canonicalFile
                                require(target.path.startsWith(root.canonicalPath+File.separator) && ++count<=2000)
                                if(entry.isDirectory) continue
                                target.parentFile?.mkdirs()
                                target.outputStream().buffered().use { total+=zip.copyTo(it) }
                                require(total<=32000000)
                            }
                        }
                    }
                    check(File(root,"danmu_api/worker.js").isFile)
                    marker.writeText("1.21.3")
                }
                root.listFiles()?.filter { it.name.endsWith(".ready") }?.forEach { it.delete() }
                NodeNativeBridge.load(this)
                NodeNativeBridge.start(arrayOf("node",File(root,"start.cjs").path,key),root.path)
            } catch(error:Exception) {
                android.util.Log.w("LogVar","Startup failed: "+error.javaClass.simpleName)
            } catch(error:LinkageError) {
                android.util.Log.w("LogVar","Node unavailable")
            } finally {
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        },"logvar").start()
        return Binder()
    }
    override fun onDestroy(){
        super.onDestroy()
        android.os.Process.killProcess(android.os.Process.myPid())
    }
}

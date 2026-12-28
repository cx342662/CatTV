package com.github.avbox.osc.util

import android.content.Context

import com.github.avbox.osc.util.kv.KVCodec
import com.tencent.mmkv.MMKV

object KV {

    private const val MMAP_ID = "avbox_kv"

    private var store: MMKV? = null
    private lateinit var ratingKey: LocalRatingKey
    internal val initialized: Boolean get() = store != null

    @JvmStatic
    fun init(context: Context) {
        val appContext = context.applicationContext ?: context
        MMKV.initialize(appContext)
        store = MMKV.mmkvWithID(MMAP_ID, MMKV.SINGLE_PROCESS_MODE)
        ratingKey = createRatingKey(appContext, requireStore())
    }

    private fun createRatingKey(context: Context, shared: MMKV): LocalRatingKey {
        val key = KVKeys.MDBLIST_API_KEY
        val privateStore by lazy {
            requireNotNull(MMKV.mmkvWithID("local_ratings", context.noBackupFilesDir.absolutePath))
        }
        return LocalRatingKey(
            legacy = { if (shared.containsKey(key)) shared.decodeString(key) else null },
            removeLegacy = {
                shared.removeValueForKey(key)
                shared.trim()
                shared.sync()
            },
            local = { if (privateStore.containsKey(key)) privateStore.decodeString(key) else null },
            save = { value ->
                val saved = if (value != null) privateStore.encode(key, value) else {
                    privateStore.removeValueForKey(key)
                    true
                }
                if (saved && shared.containsKey(key)) privateStore.sync()
                saved
            },
        )
    }

    internal fun migrateRatingKey() {
        if (runCatching { requireStore().containsKey(KVKeys.MDBLIST_API_KEY) }.getOrDefault(false)) ratingKey.read()
    }

    @JvmStatic
    fun <T> put(key: String, value: T?): Boolean {
        val instance = requireStore()
        if (key == KVKeys.MDBLIST_API_KEY) {
            if (value != null && value !is String) return false
            return ratingKey.write(value as String?)
        }
        if (value == null) {
            instance.removeValueForKey(key)
            return true
        }
        val encoded: String
        try {
            encoded = KVCodec.encode(value)
        } catch (e: Throwable) {
            AppLog.e("echo-kv encode-failed key=" + key + " valueType=" + value.javaClass.name + " " + e.message)
            return false
        }
        val ok = instance.encode(key, encoded)
        if (!ok) AppLog.e("echo-kv put-failed key=" + key + " valueType=" + value.javaClass.name)
        return ok
    }

    @JvmStatic
    fun <T> get(key: String): T? {
        return getInternal(key, null)
    }

    @JvmStatic
    fun <T> get(key: String, defaultValue: T?): T {
        @Suppress("UNCHECKED_CAST")
        return getInternal(key, defaultValue) as T
    }

    private fun <T> getInternal(key: String, defaultValue: T?): T? {
        Probe.countKvCall()
        if (key == KVKeys.MDBLIST_API_KEY) {
            @Suppress("UNCHECKED_CAST")
            return (ratingKey.read() as T?) ?: defaultValue
        }
        return KVCodec.decode(key, requireStore(), defaultValue)
    }

    @JvmStatic
    fun contains(key: String): Boolean {
        if (key == KVKeys.MDBLIST_API_KEY) return ratingKey.read() != null
        return requireStore().containsKey(key)
    }

    @JvmStatic
    fun delete(key: String) {
        if (key == KVKeys.MDBLIST_API_KEY) ratingKey.write(null)
        else requireStore().removeValueForKey(key)
    }

    @JvmStatic
    fun keys(prefix: String): List<String> {
        val all = requireStore().allKeys()
        val matched = ArrayList<String>()
        if (all == null) return matched
        for (key in all) {
            if (key != null && key != KVKeys.MDBLIST_API_KEY && key.startsWith(prefix)) matched.add(key)
        }
        return matched
    }

    internal fun flushBackupWrites() { requireStore().sync() }

    private fun requireStore(): MMKV {
        val instance = store
        if (instance == null) throw IllegalStateException("KV.init(Context) 未调用") // i18n: keep(异常消息)
        return instance
    }
}

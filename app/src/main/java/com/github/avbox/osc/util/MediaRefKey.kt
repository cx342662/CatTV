package com.github.avbox.osc.util

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object MediaRefKey {
    private val store = PrivateMediaFile("CatTV.MediaRef.v1", "mediaref.v1")
    fun read() = runCatching { store.read() }.getOrDefault("")
    fun save(value: String) {
        require(value.isEmpty() || value.matches(Regex("mref_[A-Za-z0-9_-]{16,256}")))
        store.save(value)
    }
}

internal class PrivateMediaFile(private val alias: String, private val name: String) {
    private val file get() = AtomicFile(File(requireNotNull(AppContextHolder.context()).noBackupFilesDir,name))
    private fun key():SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    @Synchronized fun read():String {
        val bytes=try { file.readFully() } catch (_: java.io.FileNotFoundException) { return "" }
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
            doFinal(bytes,12,bytes.size-12).decodeToString()
        }
    }
    @Synchronized fun save(value:String) {
        if(value.isEmpty()){ file.delete(); return }
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        require(cipher.iv.size==12)
        val bytes=cipher.iv+cipher.doFinal(value.encodeToByteArray())
        val dest=file
        val out=dest.startWrite()
        try { out.write(bytes);dest.finishWrite(out) }
        catch(e:Exception){dest.failWrite(out);throw e}
    }
}

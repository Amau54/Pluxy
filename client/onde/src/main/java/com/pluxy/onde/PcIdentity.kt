package com.pluxy.onde

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.interfaces.RSAPublicKey

internal object PcIdentity {
    private const val ALIAS = "onde-pc-sender"

    @Synchronized
    fun signedOffer(nonce: String, token: String, url: String): String {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setKeySize(2048)
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .build())
                generateKeyPair()
            }
        }
        val key = store.getEntry(ALIAS, null) as KeyStore.PrivateKeyEntry
        val public = key.certificate.publicKey as RSAPublicKey
        val modulus = public.modulus.toByteArray().takeLast(256).toByteArray()
        val name = Build.MODEL.filter { !it.isISOControl() }.take(48)
        val time = System.currentTimeMillis() / 1000
        val message = listOf("ONDE_OFFER_2", nonce, token, url, time.toString(), encode(modulus),
            encode(public.publicExponent.toByteArray()), name).joinToString("\t")
        val signature = Signature.getInstance("SHA256withRSA").apply {
            initSign(key.privateKey)
            update(message.toByteArray(Charsets.UTF_8))
        }.sign()
        return "$message\t${encode(signature)}"
    }

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
}

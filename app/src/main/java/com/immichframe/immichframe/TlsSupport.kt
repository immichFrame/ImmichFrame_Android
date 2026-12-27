package com.immichframe.immichframe

import android.os.Build
import android.util.Log
import org.conscrypt.Conscrypt
import java.security.Security

/**
 * Android only supports TLS 1.3 natively since Android 10. On older versions, use the bundled
 * Conscrypt so that OkHttp can connect to servers that only accept TLS 1.3.
 * WebView is not affected: it ships its own TLS stack.
 */
object TlsSupport {
    private const val TAG = "TlsSupport"

    fun install() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return

        try {
            // By default on Android, Conscrypt doesn't provide a TrustManager: the platform's one
            // is still used, so network_security_config.xml (user-installed CAs) still applies.
            Security.insertProviderAt(Conscrypt.newProvider(), 1)
        } catch (e: Throwable) {
            // E.g. UnsatisfiedLinkError if the native library can't be loaded:
            // keep using the platform's TLS stack.
            Log.w(TAG, "Conscrypt not available, TLS 1.3 won't be supported", e)
        }
    }
}

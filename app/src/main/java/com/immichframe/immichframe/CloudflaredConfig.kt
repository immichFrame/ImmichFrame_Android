package com.immichframe.immichframe

import android.content.Context

/** Build-time Cloudflare settings and the cloudflared processes they require. */
internal data class CloudflaredConfig(
    val accessHostname: String,
    val clientId: String,
    val clientSecret: String,
    val tunnelToken: String,
    val localPort: Int,
) {
    data class ProcessSpec(val name: String, val args: List<String>, val env: Map<String, String>)

    val isEnabled: Boolean get() = accessHostname.isNotEmpty() || tunnelToken.isNotEmpty()

    // Credentials are passed through the environment, never argv. Keep the log
    // level at info: cloudflared's debug level logs request headers (the token).
    fun processes(binary: String): List<ProcessSpec> = buildList {
        if (accessHostname.isNotEmpty()) {
            add(
                ProcessSpec(
                    "access",
                    listOf(
                        binary, "access", "tcp",
                        "--hostname", accessHostname,
                        "--url", "127.0.0.1:$localPort",
                        "--loglevel", "info",
                    ),
                    mapOf(
                        "TUNNEL_SERVICE_TOKEN_ID" to clientId,
                        "TUNNEL_SERVICE_TOKEN_SECRET" to clientSecret,
                    ),
                )
            )
        }
        if (tunnelToken.isNotEmpty()) {
            add(
                ProcessSpec(
                    "tunnel",
                    listOf(binary, "tunnel", "--no-autoupdate", "--loglevel", "info", "run"),
                    mapOf("TUNNEL_TOKEN" to tunnelToken),
                )
            )
        }
    }

    companion object {
        fun from(context: Context) = CloudflaredConfig(
            context.getString(R.string.cf_access_hostname),
            context.getString(R.string.cf_access_client_id),
            context.getString(R.string.cf_access_client_secret),
            context.getString(R.string.cf_tunnel_token),
            context.resources.getInteger(R.integer.cloudflared_local_port),
        )
    }
}

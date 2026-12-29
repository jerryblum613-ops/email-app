package com.jerryblum.mail.data

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Google sign-in. Asks for one permission, gmail.modify, which cannot permanently delete mail.
 * Google Play services keeps the credentials. The app only holds a short-lived token in memory.
 */
class Auth(private val context: Context, private val settings: Settings) : TokenSource {
    private val client by lazy { Identity.getAuthorizationClient(context) }
    private val lock = Mutex()
    private var cached: String? = null
    private var cachedAt = 0L

    private val scopes = listOf(Scope("https://www.googleapis.com/auth/gmail.modify"))
    private fun account() = settings.account?.let { Account(it, "com.google") }
    private fun request() = AuthorizationRequest.builder().setRequestedScopes(scopes).apply { account()?.let(::setAccount) }.build()

    /** Returns null when access is already granted, or the screen Google wants to show. */
    suspend fun begin(): PendingIntent? {
        val result = client.authorize(request()).await()
        if (result.hasResolution()) return result.pendingIntent
        keep(result.accessToken ?: throw SignInNeeded())
        return null
    }

    fun finish(data: Intent?) = keep(client.getAuthorizationResultFromIntent(data).accessToken ?: throw SignInNeeded())

    private fun keep(token: String) {
        cached = token
        cachedAt = System.currentTimeMillis()
    }

    override suspend fun token(): String = lock.withLock {
        cached?.takeIf { System.currentTimeMillis() - cachedAt < 45 * 60_000 }?.let { return it }
        val result = try {
            client.authorize(request()).await()
        } catch (e: ApiException) {
            if (e.statusCode == CommonStatusCodes.NETWORK_ERROR || e.statusCode == CommonStatusCodes.TIMEOUT) throw IOException(e)
            throw SignInNeeded()
        }
        if (result.hasResolution()) throw SignInNeeded()
        (result.accessToken ?: throw SignInNeeded()).also(::keep)
    }

    override suspend fun invalidate(token: String) = lock.withLock {
        if (cached == token) cached = null
        runCatching { client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await() }
        Unit
    }

    suspend fun signOut() {
        cached = null
        val account = account() ?: return
        runCatching { client.revokeAccess(RevokeAccessRequest.builder().setAccount(account).setScopes(scopes).build()).await() }
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
    addOnSuccessListener { c.resume(it) }
    addOnFailureListener { c.resumeWithException(it) }
    addOnCanceledListener { c.cancel() }
}

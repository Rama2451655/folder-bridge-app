package com.example.albumsync.auth

import android.app.Activity
import android.content.Context
import com.example.albumsync.R
import com.microsoft.identity.client.AcquireTokenParameters
import com.microsoft.identity.client.AcquireTokenSilentParameters
import com.microsoft.identity.client.AuthenticationCallback
import com.microsoft.identity.client.IAccount
import com.microsoft.identity.client.IAuthenticationResult
import com.microsoft.identity.client.IPublicClientApplication
import com.microsoft.identity.client.ISingleAccountPublicClientApplication
import com.microsoft.identity.client.PublicClientApplication
import com.microsoft.identity.client.exception.MsalException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class MsalAuthManager(private val context: Context) {

    private val scopes = listOf("Files.ReadWrite", "User.Read")

    private suspend fun getApp(): ISingleAccountPublicClientApplication =
        suspendCancellableCoroutine { cont ->
            PublicClientApplication.createSingleAccountPublicClientApplication(
                context,
                R.raw.auth_config_single_account,
                object : IPublicClientApplication.ISingleAccountApplicationCreatedListener {
                    override fun onCreated(application: ISingleAccountPublicClientApplication) {
                        cont.resume(application)
                    }

                    override fun onError(exception: MsalException) {
                        cont.resumeWithException(exception)
                    }
                }
            )
        }

    suspend fun getCurrentAccount(): IAccount? {
        val app = getApp()
        return suspendCancellableCoroutine { cont ->
            app.getCurrentAccountAsync(object : ISingleAccountPublicClientApplication.CurrentAccountCallback {
                override fun onAccountLoaded(activeAccount: IAccount?) {
                    cont.resume(activeAccount)
                }

                override fun onAccountChanged(priorAccount: IAccount?, currentAccount: IAccount?) {
                    cont.resume(currentAccount)
                }

                override fun onError(exception: MsalException) {
                    cont.resume(null)
                }
            })
        }
    }

    suspend fun signIn(activity: Activity): IAuthenticationResult {
        val app = getApp()
        return suspendCancellableCoroutine { cont ->
            val params = AcquireTokenParameters.Builder()
                .startAuthorizationFromActivity(activity)
                .withScopes(scopes)
                .withCallback(object : AuthenticationCallback {
                    override fun onSuccess(authenticationResult: IAuthenticationResult) {
                        cont.resume(authenticationResult)
                    }

                    override fun onError(exception: MsalException) {
                        cont.resumeWithException(exception)
                    }

                    override fun onCancel() {
                        cont.resumeWithException(IllegalStateException("Sign-in cancelled"))
                    }
                })
                .build()
            app.acquireToken(params)
        }
    }

    suspend fun acquireTokenSilently(): String? {
        val app = getApp()
        val account = getCurrentAccount() ?: return null
        val authority = app.configuration.defaultAuthority.authorityURL.toString()

        return suspendCancellableCoroutine { cont ->
            val silentParams = AcquireTokenSilentParameters.Builder()
                .forAccount(account)
                .fromAuthority(authority)
                .withScopes(scopes)
                .withCallback(object : AuthenticationCallback {
                    override fun onSuccess(authenticationResult: IAuthenticationResult) {
                        cont.resume(authenticationResult.accessToken)
                    }

                    override fun onError(exception: MsalException) {
                        cont.resume(null)
                    }

                    override fun onCancel() {
                        cont.resume(null)
                    }
                })
                .build()
            app.acquireTokenSilentAsync(silentParams)
        }
    }
}

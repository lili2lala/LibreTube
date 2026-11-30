/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2015 Ramon Mifsud), GPLv3.
 */
package free.rm.skytube.app

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkInfo
import android.os.Build
import android.os.Looper
import android.os.StrictMode
import android.util.Log
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.net.ConnectivityManagerCompat
import androidx.multidex.MultiDexApplication
import free.rm.skytube.BuildConfig
import free.rm.skytube.R
import io.reactivex.rxjava3.exceptions.UndeliverableException
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException
import java.net.SocketException

/**
 * SkyTube KTV Edition Application entry point.
 */
class SkyTubeApp : MultiDexApplication() {

    lateinit var appSettings: Settings
        private set

    override fun onCreate() {
        super.onCreate()
        skyTubeApp = this
        appSettings = Settings(this)
        setupRxJava()
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectNetwork()
                    .penaltyLog()
                    .build()
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectLeakedClosableObjects()
                    .penaltyLog()
                    .build()
            )
        }
    }

    private fun setupRxJava() {
        RxJavaPlugins.setErrorHandler { raw ->
            val e = if (raw is UndeliverableException) raw.cause else raw
            if (e is IOException || e is SocketException || e is InterruptedException) {
                return@setErrorHandler
            }
            if (e is NullPointerException || e is IllegalArgumentException || e is IllegalStateException) {
                Thread.currentThread().uncaughtExceptionHandler?.uncaughtException(
                    Thread.currentThread(),
                    e
                )
                return@setErrorHandler
            }
            Log.e(TAG, "Undeliverable RxJava exception: ${e?.message}", e)
        }
    }

    companion object {
        private const val TAG = "SkyTubeKtvApp"
        private const val PREFS_NAME = "skytube_ktv_prefs"

        @Volatile
        private lateinit var skyTubeApp: SkyTubeApp

        @RequiresApi(api = Build.VERSION_CODES.M)
        private fun uiThreadImpl() {
            if (!Looper.getMainLooper().isCurrentThread) {
                throw RuntimeException("Expected to be executing on UI thread!")
            }
        }

        @JvmStatic
        fun uiThread() {
            if (BuildConfig.DEBUG && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                uiThreadImpl()
            }
        }

        @RequiresApi(api = Build.VERSION_CODES.M)
        private fun nonUiThreadImpl() {
            if (Looper.getMainLooper().isCurrentThread) {
                throw RuntimeException("Expected to be NOT blocking the UI thread!")
            }
        }

        @JvmStatic
        fun nonUiThread() {
            if (BuildConfig.DEBUG && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                nonUiThreadImpl()
            }
        }

        @JvmStatic
        fun getStr(stringResId: Int): String = skyTubeApp.getString(stringResId)

        @JvmStatic
        fun getPreferenceManager(): SharedPreferences =
            skyTubeApp.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        @JvmStatic
        fun getContext(): Context = skyTubeApp.applicationContext

        @JvmStatic
        fun getSettings(): Settings = skyTubeApp.appSettings

        @JvmStatic
        fun isActiveNetworkMetered(): Boolean {
            val cm = ContextCompat.getSystemService(skyTubeApp, ConnectivityManager::class.java)
            return cm != null && ConnectivityManagerCompat.isActiveNetworkMetered(cm)
        }

        @Suppress("DEPRECATION")
        @JvmStatic
        fun getNetworkInfo(context: Context): NetworkInfo? {
            val cm = ContextCompat.getSystemService(context, ConnectivityManager::class.java)
            return cm?.activeNetworkInfo
        }

        @Suppress("DEPRECATION")
        @JvmStatic
        fun isConnected(context: Context): Boolean {
            val info = getNetworkInfo(context)
            return info != null && info.isConnected
        }

        @JvmStatic
        fun notifyUserOnError(ctx: Context, throwable: Throwable?) {
            if (throwable == null) return
            if (throwable is ReCaptchaException) {
                Log.e(TAG, "ReCaptcha required: ${throwable.message}", throwable)
                Toast.makeText(ctx, R.string.recaptcha_challenge_requested, Toast.LENGTH_LONG).show()
                return
            }
            val message = throwable.message
            if (message != null) {
                Log.e(TAG, "Error: $message", throwable)
                val toastText = if (message.contains("resolve host")) {
                    ctx.getString(R.string.ktv_error_no_network)
                } else {
                    message
                }
                Toast.makeText(ctx, toastText, Toast.LENGTH_LONG).show()
            }
        }
    }
}

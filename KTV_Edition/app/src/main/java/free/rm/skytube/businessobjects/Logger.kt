/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2018 Ramon Mifsud), GPLv3.
 */
package free.rm.skytube.businessobjects

import android.util.Log

object Logger {
    private const val TAG = "SkyTube_"

    @JvmStatic
    fun i(obj: Any, format: String, vararg args: Any?) {
        Log.i(TAG + obj.javaClass.simpleName, formatMsg(format, *args))
    }

    @JvmStatic
    fun d(obj: Any, format: String, vararg args: Any?) {
        Log.d(TAG + obj.javaClass.simpleName, formatMsg(format, *args))
    }

    @JvmStatic
    fun w(obj: Any, format: String, vararg args: Any?) {
        Log.w(TAG + obj.javaClass.simpleName, formatMsg(format, *args))
    }

    @JvmStatic
    fun e(obj: Any, msg: String, tr: Throwable?) {
        Log.e(TAG + obj.javaClass.simpleName, msg, tr)
    }

    @JvmStatic
    fun e(obj: Any, format: String, vararg args: Any?) {
        Log.e(TAG + obj.javaClass.simpleName, formatMsg(format, *args))
    }

    @JvmStatic
    fun e(obj: Any, error: Throwable?, format: String, vararg args: Any?) {
        Log.e(TAG + obj.javaClass.simpleName, formatMsg(format, *args), error)
    }

    private fun formatMsg(format: String, vararg args: Any?): String {
        return if (args.isNotEmpty()) String.format(format, *args) else format
    }
}

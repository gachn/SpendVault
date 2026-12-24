@file:JvmName("Log")

package android.util

// The android.jar used by JVM tests throws on every call; this stands in for it so code that logs
// can be tested. Only the overloads AppLog uses.
fun d(tag: String?, msg: String): Int = 0

fun i(tag: String?, msg: String): Int = 0

fun w(tag: String?, msg: String?): Int = 0

fun w(tag: String?, msg: String?, tr: Throwable?): Int = 0

fun e(tag: String?, msg: String?): Int = 0

fun e(tag: String?, msg: String?, tr: Throwable?): Int = 0

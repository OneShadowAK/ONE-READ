package com.oneread.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Verifies the exact JVM method signature of [SherpaAndroidTtsCallback] required by
 * native `libsherpa-onnx-jni.so` (v1.13.8):
 * `GetMethodID(cls, "invoke", "([F)Ljava/lang/Integer;")`.
 */
class AndroidSherpaCallbackTest {

    @Test
    fun `SherpaAndroidTtsCallback exposes exact non-static invoke(FloatArray) returning boxed java lang Integer`() {
        val method = SherpaAndroidTtsCallback::class.java.getDeclaredMethod("invoke", FloatArray::class.java)
        assertNotNull(method)
        assertFalse("Callback invoke must be non-static", Modifier.isStatic(method.modifiers))
        assertTrue("Callback invoke must be public", Modifier.isPublic(method.modifiers))
        assertFalse("Callback invoke must not be synthetic lambda bridge only", method.isSynthetic)
        assertEquals(
            "JNI GetMethodID requires boxed java.lang.Integer return type",
            java.lang.Integer::class.java,
            method.returnType
        )
        assertTrue(
            "Callback must implement kotlin.jvm.functions.Function1",
            kotlin.jvm.functions.Function1::class.java.isAssignableFrom(SherpaAndroidTtsCallback::class.java)
        )
    }

    @Test
    fun `SherpaAndroidTtsCallback handles chunks, null safely, capping, and cancellation`() {
        val cancelled = AtomicBoolean(false)
        val callback = SherpaAndroidTtsCallback(System.nanoTime(), cancelled)

        for (i in 1..40) {
            val res = callback.invoke(FloatArray(i * 10))
            assertEquals(Integer.valueOf(1), res)
        }
        assertEquals(Integer.valueOf(1), callback.invoke(null))
        assertEquals(41, callback.callbackCount)
        assertTrue(callback.firstCallbackMs >= 0L)
        assertEquals(32, callback.chunkSizesList.size)
        assertEquals(10, callback.chunkSizesList.first())

        cancelled.set(true)
        assertEquals(Integer.valueOf(0), callback.invoke(FloatArray(128)))
        assertEquals(41, callback.callbackCount)
    }
}

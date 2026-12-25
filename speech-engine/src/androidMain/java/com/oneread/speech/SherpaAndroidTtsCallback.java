package com.oneread.speech;

import androidx.annotation.Keep;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import kotlin.jvm.functions.Function1;

/**
 * Explicit non-lambda {@link Function1} implementation for Sherpa-ONNX Android JNI callbacks.
 *
 * <p>{@code libsherpa-onnx-jni.so} resolves {@code GetMethodID(cls, "invoke", "([F)Ljava/lang/Integer;")}
 * on the Java callback object passed to {@code generateWithCallbackImpl} and
 * {@code generateWithConfigImpl}. Kotlin lambdas for {@code (FloatArray) -> Int} compile via D8
 * into synthetic {@code $$ExternalSyntheticLambda*} classes exposing only erased
 * {@code invoke(Object)Object}, causing {@link NoSuchMethodError} and fatal JNI aborts.
 */
@Keep
public final class SherpaAndroidTtsCallback implements Function1<float[], Integer> {
    private static final int MAX_TRACKED_CHUNKS = 32;

    private final long startNano;
    private final AtomicBoolean cancelled;
    private volatile long firstCallbackMs = -1L;
    private volatile int callbackCount = 0;
    private final int[] chunkSizes = new int[MAX_TRACKED_CHUNKS];
    private int chunkSizeCount = 0;

    public SherpaAndroidTtsCallback(long startNano, AtomicBoolean cancelled) {
        this.startNano = startNano;
        this.cancelled = cancelled;
    }

    @Keep
    @Override
    public Integer invoke(float[] samples) {
        try {
            if (cancelled != null && cancelled.get()) {
                return Integer.valueOf(0);
            }
            callbackCount++;
            if (firstCallbackMs < 0L) {
                firstCallbackMs = Math.max(0L, (System.nanoTime() - startNano) / 1_000_000L);
            }
            if (samples != null && chunkSizeCount < MAX_TRACKED_CHUNKS) {
                chunkSizes[chunkSizeCount++] = samples.length;
            }
            return Integer.valueOf(1);
        } catch (Throwable ignored) {
            // Never allow a pending Java exception across the Sherpa-ONNX JNI boundary.
            return Integer.valueOf(1);
        }
    }

    public long getFirstCallbackMs() {
        return firstCallbackMs;
    }

    public int getCallbackCount() {
        return callbackCount;
    }

    public List<Integer> getChunkSizesList() {
        int count = Math.min(chunkSizeCount, MAX_TRACKED_CHUNKS);
        List<Integer> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(chunkSizes[i]);
        }
        return list;
    }
}

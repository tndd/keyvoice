package com.keyvoice.ai

import com.keyvoice.ai.asr.MicrophoneTestSource
import com.keyvoice.ai.asr.captureDictation
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureDictationTest {
    @After fun clearMicrophone() { MicrophoneTestSource.source = null }

    @Test fun keepsFirstChunksEvenIfStoppedBeforeModelIsReady() = runBlocking {
        val sent = CompletableDeferred<Unit>()
        val started = AtomicBoolean()
        val stop = AtomicBoolean()
        MicrophoneTestSource.source = { _, send ->
            check(started.get())
            send(floatArrayOf(1f))
            send(floatArrayOf(2f))
            stop.set(true)
            sent.complete(Unit)
        }
        withTimeout(5000) {
            captureDictation(stop, { started.set(true) }) { chunks ->
                sent.await()
                val received = mutableListOf<Float>()
                for (chunk in chunks) received += chunk.single()
                assertEquals(listOf(1f, 2f), received)
            }
        }
    }

    @Test fun preparationFailureStopsMicrophoneAndAllowsRestart() = runBlocking {
        val opened = CompletableDeferred<Unit>()
        val released = AtomicBoolean()
        MicrophoneTestSource.source = { _, _ ->
            try {
                opened.complete(Unit)
                awaitCancellation()
            } finally {
                released.set(true)
            }
        }
        withTimeout(5000) {
            val failure = runCatching {
                captureDictation(AtomicBoolean(), {}) { opened.await(); error("準備失敗") }
            }
            assertEquals("準備失敗", failure.exceptionOrNull()?.message)
            assertTrue(released.get())
            MicrophoneTestSource.source = { _, send -> send(floatArrayOf(3f)) }
            captureDictation(AtomicBoolean(), {}) { assertEquals(3f, it.receive().single()) }
        }
    }

    @Test fun immediateStopDoesNotOpenMicrophone() = runBlocking {
        captureDictation(AtomicBoolean(true), { error("停止済み") }) {
            assertTrue(it.receiveCatching().isClosed)
        }
    }
}

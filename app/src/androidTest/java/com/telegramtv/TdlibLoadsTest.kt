package com.telegramtv

import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Needs no Telegram account: checks that the native library loads and matches the Java classes. */
class TdlibLoadsTest {
    @Test fun answersARequest() {
        val found = Client.execute(TdApi.GetTextEntities("see @telegram"))
        assertEquals(1, found.entities.size)
    }

    @Test fun clientAsksForParameters() {
        Client.execute(TdApi.SetLogVerbosityLevel(1))
        val asked = CountDownLatch(1)
        Client.create({
            if (it is TdApi.UpdateAuthorizationState &&
                it.authorizationState is TdApi.AuthorizationStateWaitTdlibParameters
            ) asked.countDown()
        }, null, null)
        assertTrue(asked.await(15, TimeUnit.SECONDS))
    }
}

package ru.gohasoft.wanderingtable.service

import com.google.firebase.messaging.BatchResponse
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingException
import com.google.firebase.messaging.MessagingErrorCode
import com.google.firebase.messaging.SendResponse
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class FirebasePushNotificationSenderTest {
    private val messaging = mockk<FirebaseMessaging>()
    private val sender = FirebasePushNotificationSender(messaging)

    private fun failure(code: MessagingErrorCode) {
        val exception = mockk<FirebaseMessagingException>()
        every { exception.messagingErrorCode } returns code
        val response = mockk<SendResponse>()
        every { response.isSuccessful } returns false
        every { response.exception } returns exception
        val batch = mockk<BatchResponse>()
        every { batch.failureCount } returns 1
        every { batch.responses } returns listOf(response)
        every { messaging.sendEachForMulticast(any()) } returns batch
    }

    @Test
    fun `temporary FCM errors are propagated so reminder claims can roll back`() {
        failure(MessagingErrorCode.UNAVAILABLE)
        assertThatThrownBy { sender.sendToDevices(listOf("token"), mapOf("type" to "NEWS")) }
            .isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `an unregistered token does not force endless reminder retries`() {
        failure(MessagingErrorCode.UNREGISTERED)
        assertThatCode { sender.sendToDevices(listOf("token"), mapOf("type" to "NEWS")) }
            .doesNotThrowAnyException()
    }
}

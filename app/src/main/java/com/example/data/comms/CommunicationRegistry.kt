package com.example.data.comms

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.example.data.local.ChannelConfigEntity
import com.example.domain.model.CommunicationChannel
import com.example.domain.model.CommunicationIntegration
import com.example.domain.model.IntegrationStatus
import com.example.domain.model.MessageDispatchState

interface CommunicationProvider {
    val channel: CommunicationChannel
    fun inspectStatus(config: ChannelConfigEntity?): CommunicationIntegration
    fun buildNativeHandoffIntent(recipient: String?, draftBody: String?): Intent?
}

class AndroidCommunicationRegistry(private val context: Context) {

    private val providers: List<CommunicationProvider> = listOf(
        ExternalMessengerProvider(CommunicationChannel.WHATSAPP, "https://wa.me/"),
        SmsProvider(),
        ExternalMessengerProvider(CommunicationChannel.TELEGRAM, "https://t.me/"),
        ExternalMessengerProvider(CommunicationChannel.FACEBOOK_MESSENGER, null),
        PhoneCallProvider(),
        EmailProvider()
    )

    fun evaluateAll(configs: List<ChannelConfigEntity>): List<CommunicationIntegration> {
        val byName = configs.associateBy { it.channelName }
        return providers.map { it.inspectStatus(byName[it.channel.name]) }
    }

    fun buildHandoffIntent(channel: CommunicationChannel, recipient: String? = null, body: String? = null): Intent? =
        providers.firstOrNull { it.channel == channel }?.buildNativeHandoffIntent(recipient, body)

    private fun isPackageInstalled(packageName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun canResolveIntent(intent: Intent): Boolean {
        return intent.resolveActivity(context.packageManager) != null
    }

    private inner class ExternalMessengerProvider(
        override val channel: CommunicationChannel,
        private val fallbackWebUri: String?
    ) : CommunicationProvider {
        override fun inspectStatus(config: ChannelConfigEntity?): CommunicationIntegration {
            val installed = channel.packageName?.let { isPackageInstalled(it) } ?: false
            val account = config?.configuredAccount.orEmpty()
            val status = when {
                config?.connected == true && account.isNotBlank() -> IntegrationStatus.NOT_YET_IMPLEMENTED
                else -> IntegrationStatus.NOT_CONNECTED
            }
            val notes = when {
                installed && account.isNotBlank() ->
                    "Native app detected on device. Automated Cloud/Bot API delivery is not implemented; opening native app prepares a local handoff only (delivery unconfirmed)."
                installed ->
                    "App installed on device. No business API webhook or account linked."
                else ->
                    "External transport requires server-side webhook/API adapter (not yet implemented)."
            }
            val handoffAvailable = installed || fallbackWebUri != null
            return CommunicationIntegration(
                channel = channel,
                status = status,
                configuredAccount = account,
                nativeAppInstalled = installed,
                notes = notes,
                supportsNativeHandoff = handoffAvailable,
                lastDispatchState = if (handoffAvailable && config?.connected == true) MessageDispatchState.PREPARED else null
            )
        }

        override fun buildNativeHandoffIntent(recipient: String?, draftBody: String?): Intent? {
            val pkg = channel.packageName
            if (pkg != null && isPackageInstalled(pkg)) {
                return context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            return fallbackWebUri?.let { base ->
                Intent(Intent.ACTION_VIEW, Uri.parse(base)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
        }
    }

    private inner class SmsProvider : CommunicationProvider {
        override val channel = CommunicationChannel.SMS

        override fun inspectStatus(config: ChannelConfigEntity?): CommunicationIntegration {
            val handlerAvailable = canResolveIntent(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")))
            val account = config?.configuredAccount.orEmpty()
            val status = if (config?.connected == true) {
                IntegrationStatus.PERMISSION_REQUIRED
            } else {
                IntegrationStatus.NOT_CONNECTED
            }
            val notes = if (handlerAvailable) {
                "Device SMS composer available via zero-permission handoff (Draft/Prepared only; Android does not confirm SMS delivery). Background SEND_SMS is not enabled."
            } else {
                "No SMS handler detected on this device/emulator."
            }
            return CommunicationIntegration(
                channel = channel,
                status = status,
                configuredAccount = account,
                nativeAppInstalled = handlerAvailable,
                notes = notes,
                supportsNativeHandoff = handlerAvailable,
                lastDispatchState = if (handlerAvailable && config?.connected == true) MessageDispatchState.PREPARED else null
            )
        }

        override fun buildNativeHandoffIntent(recipient: String?, draftBody: String?): Intent? {
            val target = recipient?.trim().orEmpty()
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$target")).apply {
                if (!draftBody.isNullOrBlank()) putExtra("sms_body", draftBody)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return if (canResolveIntent(intent)) intent else null
        }
    }

    private inner class PhoneCallProvider : CommunicationProvider {
        override val channel = CommunicationChannel.PHONE_CALLS

        override fun inspectStatus(config: ChannelConfigEntity?): CommunicationIntegration {
            val dialerAvailable = canResolveIntent(Intent(Intent.ACTION_DIAL, Uri.parse("tel:")))
            val account = config?.configuredAccount.orEmpty()
            val status = when {
                config?.connected == true && dialerAvailable -> IntegrationStatus.CONNECTED
                dialerAvailable -> IntegrationStatus.NOT_CONNECTED
                else -> IntegrationStatus.NOT_YET_IMPLEMENTED
            }
            val notes = if (dialerAvailable) {
                "Android Dialer handoff ready (opens native dialer only; call placement/outcome is user-controlled)."
            } else {
                "No telephony dialer available on this device/emulator."
            }
            return CommunicationIntegration(
                channel = channel,
                status = status,
                configuredAccount = account,
                nativeAppInstalled = dialerAvailable,
                notes = notes,
                supportsNativeHandoff = dialerAvailable,
                lastDispatchState = if (dialerAvailable && config?.connected == true) MessageDispatchState.PREPARED else null
            )
        }

        override fun buildNativeHandoffIntent(recipient: String?, draftBody: String?): Intent? {
            val number = recipient?.trim().orEmpty()
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return if (canResolveIntent(intent)) intent else null
        }
    }

    private inner class EmailProvider : CommunicationProvider {
        override val channel = CommunicationChannel.EMAIL

        override fun inspectStatus(config: ChannelConfigEntity?): CommunicationIntegration {
            val mailAvailable = canResolveIntent(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")))
            val account = config?.configuredAccount.orEmpty()
            val status = when {
                config?.connected == true && account.isNotBlank() && mailAvailable -> IntegrationStatus.CONNECTED
                config?.connected == true && account.isNotBlank() -> IntegrationStatus.NOT_YET_IMPLEMENTED
                else -> IntegrationStatus.NOT_CONNECTED
            }
            val notes = if (mailAvailable) {
                "Android email composer handoff ready (opens composer with draft; delivery is never assumed). Background IMAP/SMTP/OAuth is not yet implemented."
            } else {
                "No native email client detected on this device/emulator."
            }
            return CommunicationIntegration(
                channel = channel,
                status = status,
                configuredAccount = account,
                nativeAppInstalled = mailAvailable,
                notes = notes,
                supportsNativeHandoff = mailAvailable,
                lastDispatchState = if (mailAvailable && config?.connected == true) MessageDispatchState.PREPARED else null
            )
        }

        override fun buildNativeHandoffIntent(recipient: String?, draftBody: String?): Intent? {
            val address = recipient?.trim().orEmpty()
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$address")).apply {
                if (!draftBody.isNullOrBlank()) putExtra(Intent.EXTRA_TEXT, draftBody)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return if (canResolveIntent(intent)) intent else null
        }
    }
}

package app.openfriday.assistant

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent as AIntent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/** "Turn on Do Not Disturb", "call Mom", "torch on", "set an alarm for 6", "10 minute timer", "phone on silent". */
@Singleton
class PhoneActions @Inject constructor(@ApplicationContext private val context: Context) {
    data class Result(val text: String, val launch: String? = null)

    private fun uri(i: AIntent) = i.toUri(AIntent.URI_INTENT_SCHEME)
    private fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    fun run(i: Intent.Phone): Result = when (i.kind) {
        PhoneKind.DND_ON, PhoneKind.DND_OFF -> {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (!nm.isNotificationPolicyAccessGranted) Result("I need Do Not Disturb access first. Turn on Openfriday on the next screen, then ask again.",
                uri(AIntent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)))
            else {
                nm.setInterruptionFilter(if (i.kind == PhoneKind.DND_ON) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
                Result(if (i.kind == PhoneKind.DND_ON) "Do Not Disturb is on." else "Do Not Disturb is off.")
            }
        }
        PhoneKind.SILENT, PhoneKind.VIBRATE, PhoneKind.RING -> {
            val nm = context.getSystemService(NotificationManager::class.java)
            val am = context.getSystemService(AudioManager::class.java)
            if (i.kind == PhoneKind.SILENT && !nm.isNotificationPolicyAccessGranted) Result("I need Do Not Disturb access to silence the phone. Turn on Openfriday on the next screen.",
                uri(AIntent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)))
            else runCatching {
                am.ringerMode = when (i.kind) { PhoneKind.SILENT -> AudioManager.RINGER_MODE_SILENT; PhoneKind.VIBRATE -> AudioManager.RINGER_MODE_VIBRATE; else -> AudioManager.RINGER_MODE_NORMAL }
                Result(when (i.kind) { PhoneKind.SILENT -> "Phone is on silent."; PhoneKind.VIBRATE -> "Phone is on vibrate."; else -> "Ringer is back on." })
            }.getOrElse { Result("Android didn't let me change the ringer. Try again after giving Do Not Disturb access.", uri(AIntent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))) }
        }
        PhoneKind.TORCH_ON, PhoneKind.TORCH_OFF -> runCatching {
            val cm = context.getSystemService(CameraManager::class.java)
            val id = cm.cameraIdList.first { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            cm.setTorchMode(id, i.kind == PhoneKind.TORCH_ON)
            Result(if (i.kind == PhoneKind.TORCH_ON) "Torch on." else "Torch off.")
        }.getOrElse { Result("I couldn't reach the torch. The camera may be in use.") }
        PhoneKind.WIFI -> Result("Android only lets you switch Wi-Fi yourself, so here's the Wi-Fi panel.", uri(AIntent(Settings.Panel.ACTION_WIFI)))
        PhoneKind.BLUETOOTH -> Result("Here are the Bluetooth settings.", uri(AIntent(Settings.ACTION_BLUETOOTH_SETTINGS)))
        PhoneKind.TIMER -> {
            val s = i.seconds ?: 60
            Result("Timer set for ${human(s)}.", uri(AIntent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, s).putExtra(AlarmClock.EXTRA_SKIP_UI, true)))
        }
        PhoneKind.ALARM -> {
            val t = i.time
            if (t == null) Result("What time should the alarm be?", uri(AIntent(AlarmClock.ACTION_SHOW_ALARMS)))
            else Result("Alarm set for ${t.format(DateTimeFormatter.ofPattern("h:mm a"))}.", uri(AIntent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, t.hour).putExtra(AlarmClock.EXTRA_MINUTES, t.minute).putExtra(AlarmClock.EXTRA_SKIP_UI, true)))
        }
        PhoneKind.CALL -> call(i.who.orEmpty())
    }

    private fun call(who: String): Result {
        val digits = who.filter { it.isDigit() || it == '+' }
        if (digits.length >= 6 && digits.length >= who.count { !it.isWhitespace() } - 1) return dial(digits, digits)
        if (!granted(Manifest.permission.READ_CONTACTS)) return Result("To call people by name, allow Contacts in Settings → Assistant → Phone actions.")
        val match = findContact(who) ?: return Result("I couldn't find \"$who\" in your contacts.")
        return dial(match.second, match.first)
    }

    private fun dial(number: String, name: String): Result {
        val tel = Uri.fromParts("tel", number, null)
        return if (granted(Manifest.permission.CALL_PHONE)) Result("Calling $name.", uri(AIntent(AIntent.ACTION_CALL, tel)))
        else Result("Opening the dialer for $name.", uri(AIntent(AIntent.ACTION_DIAL, tel)))
    }

    /** Best match by display name or nickname: exact, then starts-with, then contains. Mom/Amma/Mummy style names count as the same. */
    private fun findContact(who: String): Pair<String, String>? {
        val want = who.lowercase().trim()
        val aliases = when (want) {
            "mom", "mum", "mother", "mummy", "amma", "maa", "ma" -> listOf("mom", "mum", "mother", "mummy", "amma", "maa", "mama")
            "dad", "father", "daddy", "papa", "appa", "pa" -> listOf("dad", "father", "daddy", "papa", "appa", "pappa")
            else -> listOf(want)
        }
        val rows = mutableListOf<Pair<String, String>>()
        context.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY),
            null, null, ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY + " DESC")?.use { c ->
            while (c.moveToNext()) { val n = c.getString(0) ?: continue; val num = c.getString(1) ?: continue; rows += n to num }
        }
        fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        for (a in aliases) rows.firstOrNull { norm(it.first) == a }?.let { return it }
        for (a in aliases) rows.firstOrNull { norm(it.first).split(" ").contains(a) }?.let { return it }
        for (a in aliases) rows.filter { norm(it.first).startsWith(a) }.minByOrNull { it.first.length }?.let { return it }
        return rows.filter { want.length >= 3 && norm(it.first).contains(want) }.minByOrNull { it.first.length }
    }

    private fun human(s: Int) = when {
        s % 3600 == 0 -> "${s / 3600} hour" + if (s / 3600 == 1) "" else "s"
        s % 60 == 0 -> "${s / 60} minute" + if (s / 60 == 1) "" else "s"
        else -> "$s seconds"
    }
}

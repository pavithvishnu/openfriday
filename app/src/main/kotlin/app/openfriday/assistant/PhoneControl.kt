package app.openfriday.assistant

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.flow.first

/** Starts the app after an update, so [PhoneAgent.restoreAfterUpdate] can switch phone control back on. */
class PackageReplacedReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) PhoneControl(context).restoreAfterUpdate()
    }
}

/** Switching the Accessibility service on and off; light enough to run when the app starts. */
class PhoneControl(private val context: Context) {
    private val prefs = context.getSharedPreferences("phone_control", Context.MODE_PRIVATE)
    private val component get() = android.content.ComponentName(context, FridayAgentService::class.java).flattenToString()
    private val resolver get() = context.contentResolver

    /** True once the user ran `adb shell pm grant app.openfriday android.permission.WRITE_SECURE_SETTINGS`: then one tap turns it on. */
    fun canSwitchItself() = context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Android blocks Accessibility for apps installed outside a store until "Allow restricted settings" is tapped in App info. */
    fun restricted(): Boolean = runCatching {
        val ops = context.getSystemService(android.app.AppOpsManager::class.java)
        ops.unsafeCheckOpNoThrow("android:access_restricted_settings", android.os.Process.myUid(), context.packageName) != android.app.AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    private fun services() = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().split(':').filter { it.isNotBlank() }
    private fun listed() = services().any { it.equals(component, ignoreCase = true) }

    /**
     * Turns phone control on. With the secure-settings grant it switches the service on itself (and again after each
     * update, which Android uses to switch it off). Without it, it opens Openfriday's own Accessibility page, or
     * App info first when restricted settings still block it. Returns true when it's on now.
     */
    fun enable(): Boolean {
        if (!app.openfriday.core.Edition.FULL) return false
        prefs.edit().putBoolean("wanted", true).apply()
        if (canSwitchItself() && switchOn()) return true
        runCatching { context.startActivity(setupIntent()) }.onFailure { openSettings() }
        return false
    }

    /** Openfriday's own Accessibility page, or App info first while restricted settings still block it. */
    fun setupIntent(): Intent = (if (restricted()) Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
        else Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, component)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Turns it off: with the grant it switches the service off, otherwise it opens the Accessibility page. */
    fun disable() {
        prefs.edit().putBoolean("wanted", false).apply()
        val done = canSwitchItself() && runCatching {
            Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                services().filterNot { it.equals(component, ignoreCase = true) }.joinToString(":"))
        }.isSuccess
        if (!done) openSettings()
    }

    fun openSettings() = runCatching {
        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun switchOn(): Boolean = runCatching {
        if (!listed()) Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (services() + component).joinToString(":"))
        Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        true
    }.getOrElse { android.util.Log.w("PhoneAgent", "couldn't switch the service on: ${it.message}"); false }

    /** An update switches the service off, so switch it back on if the user wanted it. */
    fun restoreAfterUpdate() {
        if (prefs.getBoolean("wanted", false) && canSwitchItself() && !listed()) {
            android.util.Log.i("PhoneAgent", "switching phone control back on after an update")
            switchOn()
        }
    }
}

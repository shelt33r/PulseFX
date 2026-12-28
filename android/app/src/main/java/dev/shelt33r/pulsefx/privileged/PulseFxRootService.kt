package dev.shelt33r.pulsefx.privileged

import android.content.Intent
import android.os.IBinder
import android.os.Process
import androidx.annotation.Keep
import com.topjohnwu.superuser.ipc.RootService
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * libsu 6.0.0 RootService running directly in a root daemon process (UID 0).
 * Uses direct sh execution (no nested `su` invocation) for Magisk / KernelSU / APatch compatibility.
 */
@Keep
class PulseFxRootService : RootService() {

    private val binder = object : IPulseFxPrivilegedBridge.Stub() {
        override fun getPrivilegeType(): String = "LIBSU_ROOT"

        override fun getUid(): Int = Process.myUid()

        override fun grantAudioCapturePermissions(packageName: String): Boolean {
            val safePkg = sanitizePackageName(packageName) ?: return false
            val appOpsMedia = runRootCmd("appops set $safePkg PROJECT_MEDIA allow").first == 0
            val appOpsRecord = runRootCmd("appops set $safePkg RECORD_AUDIO allow").first == 0
            val recordPerm = runRootCmd("pm grant $safePkg android.permission.RECORD_AUDIO").first == 0
            // Best-effort: Android 10+ may restrict pm grant on signature-level CAPTURE_AUDIO_OUTPUT.
            val capturePerm = runRootCmd("pm grant $safePkg android.permission.CAPTURE_AUDIO_OUTPUT").first == 0
            return capturePerm || (appOpsMedia && (appOpsRecord || recordPerm))
        }

        override fun setAllowCaptureByNoneBypass(enabled: Boolean, packageName: String): Boolean {
            val safePkg = sanitizePackageName(packageName) ?: return false
            val mode = if (enabled) "allow" else "default"
            val propVal = if (enabled) "1" else "0"
            val okMedia = runRootCmd("appops set $safePkg PROJECT_MEDIA $mode").first == 0
            val okRecord = runRootCmd("appops set $safePkg RECORD_AUDIO $mode").first == 0
            val okProp = runRootCmd("setprop persist.pulsefx.capture_bypass $propVal").first == 0
            return okMedia && okRecord && okProp
        }

        override fun getAudioPolicyDiagnostics(): String {
            val (code, out) = runRootCmd("dumpsys media.audio_policy")
            val snippet = out.lineSequence().take(12).joinToString("\n")
            return "uid=${Process.myUid()} type=LIBSU_ROOT ok=${code == 0}\n$snippet"
        }

        override fun destroy() {
            stopSelf()
        }
    }

    override fun onBind(intent: Intent): IBinder = binder

    private fun runRootCmd(command: String): Pair<Int, String> {
        var proc: java.lang.Process? = null
        return try {
            proc = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
            val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
            val finished = proc.waitFor(5, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return -1 to "command timeout"
            }
            proc.exitValue() to out.trim()
        } catch (t: Throwable) {
            -1 to (t.message ?: "exec failed")
        } finally {
            runCatching { proc?.destroy() }
        }
    }

    private fun sanitizePackageName(pkg: String): String? {
        val trimmed = pkg.trim()
        return if (Regex("^[a-zA-Z0-9._]+$").matches(trimmed)) trimmed else null
    }
}

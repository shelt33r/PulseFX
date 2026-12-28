package dev.shelt33r.pulsefx.privileged

import android.content.Context
import android.os.Process
import androidx.annotation.Keep
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Shizuku UserService running under Shizuku's privileged shell (UID 2000) or root (UID 0).
 * Grants protected audio capture permissions and configures capture-policy bypass helpers.
 */
@Keep
class PulseFxShizukuService : IPulseFxPrivilegedBridge.Stub {

    @Suppress("unused")
    constructor()

    @Suppress("unused")
    constructor(@Suppress("UNUSED_PARAMETER") context: Context)

    override fun getPrivilegeType(): String = if (Process.myUid() == 0) "SHIZUKU_ROOT" else "SHIZUKU_SHELL"

    override fun getUid(): Int = Process.myUid()

    override fun grantAudioCapturePermissions(packageName: String): Boolean {
        val safePkg = sanitizePackageName(packageName) ?: return false
        val commands = listOf(
            "pm grant $safePkg android.permission.CAPTURE_AUDIO_OUTPUT",
            "pm grant $safePkg android.permission.RECORD_AUDIO",
            "appops set $safePkg PROJECT_MEDIA allow",
            "appops set $safePkg RECORD_AUDIO allow"
        )
        var anyOk = false
        for (cmd in commands) {
            if (runCmd(cmd).first == 0) {
                anyOk = true
            }
        }
        return anyOk
    }

    override fun setAllowCaptureByNoneBypass(enabled: Boolean, packageName: String): Boolean {
        val safePkg = sanitizePackageName(packageName) ?: return false
        val opMode = if (enabled) "allow" else "default"
        val commands = mutableListOf(
            "appops set $safePkg PROJECT_MEDIA $opMode",
            "appops set $safePkg RECORD_AUDIO $opMode"
        )
        if (Process.myUid() == 0) {
            val propVal = if (enabled) "1" else "0"
            commands.add("setprop persist.pulsefx.capture_bypass $propVal")
        }
        var allOk = true
        for (cmd in commands) {
            val (code, _) = runCmd(cmd)
            if (code != 0) allOk = false
        }
        return allOk
    }

    override fun getAudioPolicyDiagnostics(): String {
        val uid = Process.myUid()
        val (code, out) = runCmd("dumpsys media.audio_policy")
        val summary = if (code == 0 && out.isNotBlank()) {
            out.lineSequence().take(12).joinToString("\n")
        } else {
            "dumpsys unavailable (exit=$code)"
        }
        return "uid=$uid type=${getPrivilegeType()}\n$summary"
    }

    override fun destroy() {
        exitProcess(0)
    }

    private fun runCmd(command: String): Pair<Int, String> {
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

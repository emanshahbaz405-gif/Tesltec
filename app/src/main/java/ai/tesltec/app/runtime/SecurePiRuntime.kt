package ai.tesltec.app.runtime

import android.content.Context
import ai.tesltec.core.agent.pi.PiBridgeFrame
import ai.tesltec.core.agent.pi.PiBridgeRequest
import ai.tesltec.core.agent.pi.PiJsonlParser
import java.io.BufferedWriter
import java.io.File
import java.io.InputStream
import java.io.OutputStreamWriter
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Starts only the app-bundled Pi runtime from Tesltec's private files directory.
 *
 * The Node executable and bridge entrypoint must be installed by a future, verified
 * runtime installer. No shell is used and no user-provided executable/argument is accepted.
 */
class SecurePiRuntime(
    context: Context,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        fun onFrame(frame: PiBridgeFrame)
        fun onRuntimeError(message: String)
        fun onRuntimeStopped(exitCode: Int?)
    }

    enum class State { STOPPED, STARTING, RUNNING, STOPPING, FAILED }

    private val appContext = context.applicationContext
    private val runtimeRoot = File(appContext.filesDir, "tesltec/runtime")
    private val workspacesRoot = File(appContext.filesDir, "tesltec/workspaces")
    private val nodeExecutable = File(runtimeRoot, "bin/node")
    private val bridgeEntrypoint = File(runtimeRoot, "pi-bridge/dist/bridge.mjs")
    private val ioMutex = Mutex()
    private val alive = AtomicBoolean(false)
    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var stdoutJob: Job? = null
    private var stderrJob: Job? = null
    private var monitorJob: Job? = null
    private var scope: CoroutineScope? = null
    @Volatile var state: State = State.STOPPED
        private set

    suspend fun start(projectId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            require(projectId.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "شناسه پروژه معتبر نیست." }
            check(state == State.STOPPED || state == State.FAILED) { "موتور Pi از قبل فعال است." }
            state = State.STARTING

            val privateRoot = appContext.filesDir.canonicalFile
            val node = requirePrivateFile(nodeExecutable, privateRoot, executable = true)
            validateNodeVersion(node)
            val bridge = requirePrivateFile(bridgeEntrypoint, privateRoot, executable = false)
            if (!workspacesRoot.exists()) check(workspacesRoot.mkdirs()) { "ساخت فضای کاری ناموفق بود." }
            val safeWorkspacesRoot = workspacesRoot.canonicalFile
            check(safeWorkspacesRoot.toPath().startsWith(privateRoot.toPath())) {
                "ریشه فضای کاری خارج از فضای خصوصی برنامه است."
            }
            val workspace = File(safeWorkspacesRoot, projectId)
            if (!workspace.exists()) check(workspace.mkdir()) { "ساخت فضای کاری پروژه ناموفق بود." }
            val safeWorkspace = workspace.canonicalFile
            check(safeWorkspace.toPath().startsWith(safeWorkspacesRoot.toPath())) {
                "مسیر فضای کاری خارج از محدوده مجاز است."
            }

            val builder = ProcessBuilder(node.absolutePath, bridge.absolutePath)
                .directory(safeWorkspace)
                .redirectErrorStream(false)
            builder.environment().clear()
            builder.environment()["HOME"] = safeWorkspace.absolutePath
            val tempDirectory = File(safeWorkspace, "tmp")
            if (!tempDirectory.exists()) check(tempDirectory.mkdir()) { "ساخت پوشه موقت ناموفق بود." }
            check(tempDirectory.canonicalFile.toPath().startsWith(safeWorkspace.toPath())) {
                "مسیر پوشه موقت خارج از فضای کاری پروژه است."
            }
            builder.environment()["TMPDIR"] = tempDirectory.canonicalPath
            builder.environment()["PATH"] = File(runtimeRoot, "bin").canonicalPath
            builder.environment()["LANG"] = "C.UTF-8"

            val child = builder.start()
            process = child
            writer = BufferedWriter(OutputStreamWriter(child.outputStream, Charsets.UTF_8))
            val childScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope = childScope
            alive.set(true)

            val parser = PiJsonlParser(
                onFrame = callbacks::onFrame,
                onInvalidLine = { _, _ -> callbacks.onRuntimeError("پیام نامعتبر از موتور Pi دریافت شد.") }
            )
            stdoutJob = childScope.launch { readBoundedLines(child.inputStream, MAX_STDOUT_LINE) { parser.accept(it + "\n") }; parser.flush() }
            stderrJob = childScope.launch { readBoundedLines(child.errorStream, MAX_STDERR_LINE) { line ->
                if (line.isNotBlank()) callbacks.onRuntimeError(redact(line).take(500))
            } }
            state = State.RUNNING
            monitorJob = childScope.launch {
                val exit = withContext(Dispatchers.IO) { child.waitFor() }
                alive.set(false)
                if (state != State.STOPPING) state = State.FAILED
                callbacks.onRuntimeStopped(exit)
            }
            Result.success(Unit)
        } catch (failure: Throwable) {
            if (failure is CancellationException) throw failure
            state = State.FAILED
            callbacks.onRuntimeError(failure.message ?: "راه‌اندازی موتور Pi ناموفق بود.")
            stop()
            Result.failure(failure)
        }
    }

    suspend fun send(request: PiBridgeRequest): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            check(state == State.RUNNING && alive.get()) { "موتور Pi فعال نیست." }
            val line = request.toJsonLine()
            require(line.length <= MAX_STDIN_LINE) { "درخواست از حد مجاز بزرگ‌تر است." }
            ioMutex.withLock {
                val activeWriter = writer ?: error("کانال ورودی موتور در دسترس نیست.")
                activeWriter.write(line)
                activeWriter.newLine()
                activeWriter.flush()
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Result.failure(failure)
        }
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        if (state == State.STOPPED) return@withContext
        state = State.STOPPING
        alive.set(false)
        runCatching { writer?.close() }
        writer = null
        val child = process
        if (child != null && child.isAlive) {
            child.destroy()
            var waitCount = 0
            while (child.isAlive && waitCount < 20) {
                delay(50)
                waitCount++
            }
            if (child.isAlive) child.destroyForcibly()
        }
        stdoutJob?.cancel()
        stderrJob?.cancel()
        monitorJob?.cancel()
        scope?.cancel()
        process = null
        stdoutJob = null
        stderrJob = null
        monitorJob = null
        scope = null
        state = State.STOPPED
    }


    private fun validateNodeVersion(node: File) {
        val probe = ProcessBuilder(node.absolutePath, "--version")
            .redirectErrorStream(true)
            .start()
        if (!probe.waitFor(5, TimeUnit.SECONDS)) {
            probe.destroyForcibly()
            error("بررسی نسخه Node بیش از زمان مجاز طول کشید.")
        }
        val output = probe.inputStream.use { stream ->
            val bytes = ByteArray(128)
            val count = stream.read(bytes)
            if (count <= 0) "" else String(bytes, 0, count, Charsets.UTF_8).trim()
        }
        check(probe.exitValue() == 0) { "اجرای Node برای بررسی نسخه ناموفق بود." }
        val match = Regex("^v(\\d+)\\.(\\d+)\\.(\\d+)$").matchEntire(output)
            ?: error("نسخه Node قابل تشخیص نیست.")
        val version = match.groupValues.drop(1).map(String::toInt)
        val supported = version[0] > 22 || (version[0] == 22 && version[1] >= 19)
        check(supported) { "نسخه Node باید حداقل 22.19.0 باشد." }
    }

    private fun requirePrivateFile(file: File, privateRoot: File, executable: Boolean): File {
        check(file.exists() && file.isFile) { "فایل runtime نصب نشده است: ${file.name}" }
        val canonical = file.canonicalFile
        check(canonical.toPath().startsWith(privateRoot.toPath())) { "فایل runtime خارج از فضای خصوصی برنامه است." }
        check(!java.nio.file.Files.isSymbolicLink(file.toPath())) { "فایل runtime نباید symlink باشد." }
        if (executable) check(canonical.canExecute()) { "فایل اجرایی Node قابل اجرا نیست." }
        return canonical
    }

    private suspend fun readBoundedLines(input: InputStream, maxChars: Int, onLine: (String) -> Unit) {
        val line = StringBuilder()
        val buffer = ByteArray(4096)
        var discardingOversizedLine = false
        try {
            while (currentCoroutineContext().isActive) {
                val count = withContext(Dispatchers.IO) { input.read(buffer) }
                if (count < 0) break
                for (index in 0 until count) {
                    val char = (buffer[index].toInt() and 0xff).toChar()
                    if (char == '\n') {
                        if (!discardingOversizedLine) onLine(line.toString().trimEnd('\r'))
                        line.setLength(0)
                        discardingOversizedLine = false
                    } else if (!discardingOversizedLine && line.length < maxChars) {
                        line.append(char)
                    } else if (!discardingOversizedLine) {
                        line.setLength(0)
                        discardingOversizedLine = true
                        callbacks.onRuntimeError("یک خط خروجی موتور از حد مجاز عبور کرد و کنار گذاشته شد.")
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (alive.get()) callbacks.onRuntimeError("خواندن خروجی موتور Pi با خطا مواجه شد.")
        }
    }

    private fun redact(value: String): String = value
        .replace(Regex("(?i)(api[_-]?key|token|authorization|password)(\\s*[:=]\\s*)[^\\s,;]+"), "$1$2[REDACTED]")
        .replace(Regex("sk-[A-Za-z0-9_-]{12,}"), "[REDACTED_KEY]")

    companion object {
        private const val MAX_STDOUT_LINE = 1024 * 1024
        private const val MAX_STDERR_LINE = 16 * 1024
        private const val MAX_STDIN_LINE = 1024 * 1024
    }
}

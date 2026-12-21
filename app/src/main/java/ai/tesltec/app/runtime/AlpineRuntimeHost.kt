package ai.tesltec.app.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Properties
import java.util.concurrent.TimeUnit

/**
 * Android 13+ compatible Alpine host.
 *
 * PRoot is packaged as an extracted JNI payload (libproot.so) so Android places it in
 * ApplicationInfo.nativeLibraryDir. It is launched through /system/bin/linker64; no
 * executable is copied into writable filesDir. RootFS and mutable runtime state remain
 * app-private and are installed transactionally.
 */
class AlpineRuntimeHost(context: Context) {
    data class CommandResult(val exitCode: Int, val stdout: String, val stderr: String)

    private val app = context.applicationContext
    private val base = File(app.filesDir, "tesltec")
    private val runtime = File(base, "alpine-runtime")
    private val staging = File(base, ".alpine-runtime-staging")
    private val backup = File(base, ".alpine-runtime-backup")
    private val workspaces = File(base, "workspaces")
    private val nativeProot = File(app.applicationInfo.nativeLibraryDir, "libproot.so")
    private val loaderAsset = "runtimes/alpine/arm64-v8a/loader.bin"
    private val tallocAsset = "runtimes/alpine/arm64-v8a/libtalloc.so.2"
    private val rootfsAsset = "runtimes/alpine/arm64-v8a/rootfs.tar.gz"
    private val manifestAsset = "runtimes/alpine/arm64-v8a/runtime-manifest.properties"

    suspend fun installIfNeeded(): Unit = withContext(Dispatchers.IO) {
        recoverInterruptedPromotion()
        if (isInstalled()) return@withContext
        require(android.os.Build.SUPPORTED_ABIS.any { it == "arm64-v8a" }) {
            "این نسخه Runtime فقط روی دستگاه‌های ARM64 پشتیبانی می‌شود."
        }
        check(nativeProot.isFile && nativeProot.canRead()) {
            "فایل PRoot در مسیر کتابخانه‌های بومی Android استخراج نشده است."
        }
        val manifest = loadManifest()
        verifyFile(nativeProot, manifest.getProperty("proot.sha256"))
        check(!staging.exists() || staging.deleteRecursively()) { "پاک‌سازی نصب موقت ناموفق بود." }
        check(staging.mkdirs()) { "ساخت پوشه نصب موقت ناموفق بود." }

        try {
            val hostLib = File(staging, "host/lib").apply { mkdirs() }
            val hostLoader = File(staging, "host/libexec/proot").apply { mkdirs() }
            val rootfs = File(staging, "rootfs").apply { mkdirs() }
            copyAssetVerified(loaderAsset, File(hostLoader, "loader"), manifest.getProperty("loader.sha256"), executable = true)
            copyAssetVerified(tallocAsset, File(hostLib, "libtalloc.so.2"), manifest.getProperty("libtalloc.sha256"))

            val expectedRootfs = manifest.getProperty("rootfs.sha256")
                ?: error("هش RootFS در manifest وجود ندارد.")
            verifyAsset(rootfsAsset, expectedRootfs)
            app.assets.open(rootfsAsset).use { raw ->
                GzipCompressorInputStream(BufferedInputStream(raw)).use { gzip ->
                    extractTarSafely(gzip, rootfs)
                }
            }

            check(File(rootfs, "etc/alpine-release").isFile) { "فایل نسخه Alpine در RootFS وجود ندارد." }
            check(java.nio.file.Files.exists(File(rootfs, "bin").toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) && File(rootfs, "usr").isDirectory) {
                "ساختار RootFS ناقص است."
            }
            refreshGuestResolver(rootfs, force = true)
            File(staging, ".installed").writeText("tesltec-alpine-arm64-v1\n")

            promoteAtomically()
            check(isInstalled()) { "اعتبارسنجی نصب Alpine پس از جایگزینی ناموفق بود." }
        } catch (failure: Throwable) {
            staging.deleteRecursively()
            throw failure
        }
    }

    suspend fun ensureNode(): CommandResult = withContext(Dispatchers.IO) {
        installIfNeeded()
        val probe = runGuest(listOf("/bin/sh", "-lc",
            "node -e 'const v=process.versions.node.split(\".\").map(Number); console.log(process.version); if(v[0]<22||(v[0]===22&&v[1]<19)) process.exit(1)' && npm --version"),
            timeoutSeconds = 15)
        if (probe.exitCode == 0) return@withContext probe
        val install = runGuest(listOf("/sbin/apk", "add", "--no-cache", "nodejs>=22.19.0", "npm"),
            timeoutSeconds = 300)
        check(install.exitCode == 0) { "نصب Node.js داخل Alpine ناموفق بود: ${install.stderr.take(600)}" }
        val verified = runGuest(listOf("/bin/sh", "-lc",
            "node -e 'const v=process.versions.node.split(\".\").map(Number); console.log(process.version); if(v[0]<22||(v[0]===22&&v[1]<19)) process.exit(1)' && npm --version"),
            timeoutSeconds = 20)
        check(verified.exitCode == 0) { "نسخه Node.js پس از نصب معتبر نیست: ${verified.stdout} ${verified.stderr}" }
        verified
    }

    suspend fun runGuest(
        command: List<String>,
        projectId: String = "runtime-bootstrap",
        timeoutSeconds: Long = 60,
    ): CommandResult = withContext(Dispatchers.IO) {
        require(command.isNotEmpty() && command.all { it.indexOf('\u0000') < 0 }) { "فرمان Runtime معتبر نیست." }
        require(projectId.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "شناسه پروژه معتبر نیست." }
        check(isInstalled()) { "Alpine هنوز نصب نشده است." }
        refreshGuestResolver(File(runtime, "rootfs"))
        val workspace = File(workspaces, projectId)
        if (!workspace.exists()) check(workspace.mkdirs()) { "ساخت فضای کاری پروژه ناموفق بود." }
        val safeWorkspace = workspace.canonicalFile
        check(safeWorkspace.path.startsWith(workspaces.canonicalPath + File.separator)) {
            "مسیر فضای کاری از محدوده مجاز خارج شده است."
        }

        val args = mutableListOf(
            "/system/bin/linker64",
            nativeProot.absolutePath,
            "--link2symlink", "-0", "-r", File(runtime, "rootfs").absolutePath,
            "-b", "${safeWorkspace.absolutePath}:/workspace",
            "-b", "/dev", "-b", "/proc", "-b", "/sys",
            "-w", "/workspace",
        )
        args.addAll(command)
        val builder = ProcessBuilder(args).directory(runtime)
        builder.environment().clear()
        builder.environment()["HOME"] = "/root"
        builder.environment()["PATH"] = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
        builder.environment()["PROOT_LOADER"] = File(runtime, "host/libexec/proot/loader").absolutePath
        builder.environment()["PROOT_TMP_DIR"] = File(runtime, "tmp").apply { mkdirs() }.absolutePath
        builder.environment()["LD_LIBRARY_PATH"] = File(runtime, "host/lib").absolutePath
        builder.environment()["TMPDIR"] = "/tmp"
        builder.environment()["LANG"] = "C.UTF-8"

        val process = builder.start()
        val stdout = StringBuilder()
        val stderr = StringBuilder()
        val outThread = Thread { process.inputStream.bufferedReader().useLines { seq -> seq.forEach { synchronized(stdout) { if (stdout.length < MAX_OUTPUT) stdout.append(it).append('\n') } } } }
        val errThread = Thread { process.errorStream.bufferedReader().useLines { seq -> seq.forEach { synchronized(stderr) { if (stderr.length < MAX_OUTPUT) stderr.append(it).append('\n') } } } }
        outThread.start(); errThread.start()
        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            process.destroy()
            if (!process.waitFor(500, TimeUnit.MILLISECONDS)) process.destroyForcibly()
            error("فرمان Alpine از زمان مجاز عبور کرد.")
        }
        outThread.join(1000); errThread.join(1000)
        CommandResult(process.exitValue(), synchronized(stdout) { stdout.toString() }, synchronized(stderr) { stderr.toString() })
    }

    fun isInstalled(): Boolean = nativeProot.isFile && isRuntimeDirectoryValid(runtime)

    private fun isRuntimeDirectoryValid(directory: File): Boolean =
        File(directory, ".installed").isFile &&
            File(directory, "rootfs/etc/alpine-release").isFile &&
            File(directory, "host/lib/libtalloc.so.2").isFile &&
            File(directory, "host/libexec/proot/loader").isFile

    private fun recoverInterruptedPromotion() {
        if (!runtime.exists() && backup.exists()) {
            check(backup.renameTo(runtime)) { "بازیابی نسخه قبلی Alpine ناموفق بود." }
        } else if (runtime.exists() && backup.exists()) {
            if (!isRuntimeDirectoryValid(runtime) && isRuntimeDirectoryValid(backup)) {
                check(runtime.deleteRecursively()) { "حذف نصب ناقص Alpine ناموفق بود." }
                check(backup.renameTo(runtime)) { "بازیابی نسخه سالم Alpine ناموفق بود." }
            } else {
                check(backup.deleteRecursively()) { "پاک‌سازی نسخه پشتیبان Alpine ناموفق بود." }
            }
        }
    }

    private fun refreshGuestResolver(rootfs: File, force: Boolean = false) {
        val resolvConf = File(rootfs, "etc/resolv.conf")
        val existing = if (java.nio.file.Files.isSymbolicLink(resolvConf.toPath())) null
            else runCatching { if (resolvConf.isFile) resolvConf.readText() else null }.getOrNull()
        if (!force && existing != null && !existing.startsWith(RESOLV_MARKER)) return

        val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val active = runCatching { connectivity?.activeNetwork }.getOrNull()
        val networks = buildList<Network> {
            active?.let { add(it) }
            runCatching { connectivity?.allNetworks?.toList() }.getOrNull()
                ?.filter { it != active }
                ?.let(::addAll)
        }
        val dns = networks.flatMap { network ->
            runCatching { connectivity?.getLinkProperties(network)?.dnsServers.orEmpty() }
                .getOrDefault(emptyList())
        }.mapNotNull { address -> address.hostAddress?.trim() }
            .filter { address ->
                address.isNotBlank() && !address.contains('%') &&
                    !Regex("^fe[89ab][0-9a-f]:", RegexOption.IGNORE_CASE).containsMatchIn(address)
            }
            .distinct()
            .take(3)
            .ifEmpty { listOf("1.1.1.1", "8.8.8.8") }

        val content = buildString {
            appendLine(RESOLV_MARKER)
            dns.forEach { appendLine("nameserver $it") }
            appendLine("options timeout:2 attempts:2")
        }
        val parent = resolvConf.parentFile ?: return
        if (!parent.exists() && !parent.mkdirs()) return
        val temp = File(rootfs.parentFile, ".resolv-conf-${System.nanoTime()}.tmp")
        runCatching {
            temp.writeText(content)
            temp.setReadable(true, false)
            temp.setWritable(true, true)
            check(temp.renameTo(resolvConf)) { "به‌روزرسانی DNS محیط Alpine ناموفق بود." }
        }.onFailure {
            temp.delete()
        }
    }

    private fun loadManifest(): Properties = Properties().apply {
        app.assets.open(manifestAsset).use { load(it) }
    }

    private fun verifyAsset(asset: String, expected: String) {
        val digest = MessageDigest.getInstance("SHA-256")
        app.assets.open(asset).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        check(digest.digest().toHex().equals(expected, ignoreCase = true)) {
            "اعتبارسنجی فایل Asset ناموفق بود: $asset"
        }
    }

    private fun copyAssetVerified(asset: String, destination: File, expected: String?, executable: Boolean = false) {
        require(!expected.isNullOrBlank()) { "هش فایل $asset در manifest وجود ندارد." }
        destination.parentFile?.mkdirs()
        app.assets.open(asset).use { input -> destination.outputStream().use { input.copyTo(it) } }
        verifyFile(destination, expected)
        destination.setReadable(true, true)
        if (executable) destination.setExecutable(true, true)
    }

    private fun verifyFile(file: File, expected: String?) {
        require(!expected.isNullOrBlank()) { "هش فایل Runtime مشخص نشده است." }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        check(digest.digest().toHex().equals(expected, ignoreCase = true)) {
            "اعتبارسنجی فایل Runtime ناموفق بود: ${file.name}"
        }
    }

    private fun promoteAtomically() {
        if (backup.exists()) check(backup.deleteRecursively()) { "پاک‌سازی نسخه پشتیبان ناموفق بود." }
        val hadPrevious = runtime.exists()
        if (hadPrevious) check(runtime.renameTo(backup)) { "انتقال نسخه قبلی Alpine به پشتیبان ناموفق بود." }
        try {
            check(staging.renameTo(runtime)) { "فعال‌سازی نصب جدید Alpine ناموفق بود." }
        } catch (failure: Throwable) {
            if (hadPrevious && backup.exists()) backup.renameTo(runtime)
            throw failure
        }
        if (backup.exists()) check(backup.deleteRecursively()) { "حذف نسخه پشتیبان قدیمی ناموفق بود." }
    }

    private fun extractTarSafely(input: InputStream, destination: File) {
        val root = destination.toPath().toAbsolutePath().normalize()
        val symlinkPaths = mutableSetOf<java.nio.file.Path>()
        val directoryModes = mutableListOf<Pair<File, Int>>()
        var totalBytes = 0L
        var entries = 0
        TarArchiveInputStream(input).use { tar ->
            while (true) {
                val entry = tar.nextTarEntry ?: break
                entries++
                check(entries <= MAX_ENTRIES) { "تعداد فایل‌های RootFS بیش از حد مجاز است." }
                val name = entry.name
                check(name.isNotBlank() && !name.startsWith("/") && !name.split('/').contains("..")) {
                    "مسیر ناامن در آرشیو RootFS شناسایی شد."
                }
                val relative = java.nio.file.Paths.get(name).normalize()
                if (relative.toString().isEmpty() && entry.isDirectory) continue
                check(!relative.isAbsolute && relative.none { it.toString() == ".." }) {
                    "مسیر ناامن در آرشیو RootFS شناسایی شد."
                }
                val targetPath = root.resolve(relative).normalize()
                check(targetPath.startsWith(root) && targetPath != root) {
                    "مسیر RootFS از محدوده نصب خارج شده است."
                }
                var ancestor = targetPath.parent
                while (ancestor != null && ancestor != root) {
                    check(ancestor !in symlinkPaths) { "ورود به مسیر پیوندی هنگام استخراج RootFS مجاز نیست." }
                    ancestor = ancestor.parent
                }
                val target = targetPath.toFile()
                when {
                    entry.isDirectory -> {
                        check(target.mkdirs() || target.isDirectory) { "ساخت پوشه RootFS ناموفق بود." }
                        directoryModes.add(target to entry.mode)
                    }
                    entry.isSymbolicLink -> {
                        val link = entry.linkName
                        check(link.isNotBlank() && !link.contains('\u0000')) { "پیوند RootFS معتبر نیست." }
                        val resolved = if (link.startsWith("/")) root.resolve(link.removePrefix("/"))
                            else targetPath.parent.resolve(link)
                        check(resolved.normalize().startsWith(root)) { "پیوند خارج از RootFS مجاز نیست." }
                        target.parentFile?.mkdirs()
                        Os.symlink(link, target.absolutePath)
                        symlinkPaths.add(targetPath)
                    }
                    entry.isLink -> {
                        val linkName = entry.linkName.removePrefix("./")
                        check(linkName.isNotBlank() && !linkName.startsWith("/") && !linkName.split('/').contains("..")) {
                            "پیوند سخت‌افزاری ناامن در RootFS."
                        }
                        val sourceRelative = java.nio.file.Paths.get(linkName).normalize()
                        check(!sourceRelative.isAbsolute && !sourceRelative.any { it.toString() == ".." }) {
                            "مقصد پیوند سخت‌افزاری RootFS ناامن است."
                        }
                        val sourcePath = root.resolve(sourceRelative).normalize()
                        check(sourcePath.startsWith(root) && java.nio.file.Files.isRegularFile(sourcePath, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                            "مقصد پیوند سخت‌افزاری RootFS معتبر نیست."
                        }
                        target.parentFile?.mkdirs()
                        runCatching { java.nio.file.Files.createLink(targetPath, sourcePath) }
                            .getOrElse { java.nio.file.Files.copy(sourcePath, targetPath) }
                    }
                    entry.isFile -> {
                        totalBytes += entry.size
                        check(totalBytes <= MAX_EXPANDED_BYTES) { "حجم RootFS از سقف مجاز عبور کرد." }
                        target.parentFile?.mkdirs()
                        target.outputStream().use { output -> tar.copyTo(output) }
                        applyMode(target, entry.mode, directory = false)
                    }
                    else -> Unit // Device nodes and other special entries are supplied by Android/PRoot, not extracted.
                }
            }
        }
        directoryModes.sortedByDescending { it.first.toPath().nameCount }
            .forEach { (directory, mode) -> applyMode(directory, mode, directory = true) }
    }

    private fun applyMode(file: File, mode: Int, directory: Boolean) {
        file.setReadable(mode and 0b100000000 != 0, false)
        file.setWritable(mode and 0b010000000 != 0, false)
        file.setExecutable(directory || mode and 0b001000000 != 0, false)
        // Android app-private ownership is retained; setuid/setgid bits are intentionally ignored.
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    companion object {
        private const val RESOLV_MARKER = "# Managed by Tesltec"
        private const val MAX_OUTPUT = 256 * 1024
        private const val MAX_ENTRIES = 250_000
        private const val MAX_EXPANDED_BYTES = 2L * 1024 * 1024 * 1024
    }
}

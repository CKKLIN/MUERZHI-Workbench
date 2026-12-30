package com.muerzhi.workbench

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class ReleaseInfo(
    val versionName: String,
    val tagName: String,
    val title: String,
    val releaseNotes: String,
    val apkUrl: String?,
    val htmlUrl: String,
    val apkSizeBytes: Long,
    val source: String,
)

object AppUpdater {
    private const val GITHUB_LATEST_URL =
        "https://api.github.com/repos/CKKLIN/MUERZHI-Workbench/releases/latest"
    private const val GITEE_LATEST_URL =
        "https://gitee.com/api/v5/repos/ckklin/MUERZHI-Workbench/releases/latest"
    private const val FALLBACK_RELEASES_PAGE =
        "https://github.com/CKKLIN/MUERZHI-Workbench/releases"

    suspend fun fetchLatestRelease(): ApiResult<ReleaseInfo> = withContext(Dispatchers.IO) {
        val github = fetchFromEndpoint(GITHUB_LATEST_URL, source = "GitHub")
        if (github is ApiResult.Success) return@withContext github

        val gitee = fetchFromEndpoint(GITEE_LATEST_URL, source = "Gitee")
        if (gitee is ApiResult.Success) return@withContext gitee

        github
    }

    private fun fetchFromEndpoint(endpoint: String, source: String): ApiResult<ReleaseInfo> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 10000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "MUERZHI-Workbench-Android/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
            }.orEmpty()

            if (code == 404) {
                return ApiResult.Error("尚未发布任何 Release 版本", code)
            }
            if (code !in 200..299) {
                return ApiResult.Error("$source 检查更新失败 ($code)", code)
            }

            val json = JSONObject(text)
            val tagName = json.optString("tag_name", "").trim()
            if (tagName.isBlank()) {
                return ApiResult.Error("$source 返回的 Release 数据缺少版本号")
            }
            val cleanVersion = normalizeVersion(tagName)
            val title = json.optString("name", tagName).ifBlank { tagName }
            val body = json.optString("body", "").trim()
            val htmlUrl = json.optString("html_url", "").ifBlank { FALLBACK_RELEASES_PAGE }

            var apkUrl: String? = null
            var apkSize = 0L
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    val downloadUrl = asset.optString("browser_download_url", "")
                    if (name.endsWith(".apk", ignoreCase = true) && downloadUrl.isNotBlank()) {
                        apkUrl = downloadUrl
                        apkSize = asset.optLong("size", 0L)
                        break
                    }
                }
            }

            ApiResult.Success(
                ReleaseInfo(
                    versionName = cleanVersion,
                    tagName = tagName,
                    title = title,
                    releaseNotes = body,
                    apkUrl = apkUrl,
                    htmlUrl = htmlUrl,
                    apkSizeBytes = apkSize,
                    source = source,
                )
            )
        } catch (e: Exception) {
            ApiResult.Error("$source 检查更新失败：${e.localizedMessage ?: "网络异常"}")
        } finally {
            conn?.disconnect()
        }
    }

    fun normalizeVersion(raw: String): String {
        return raw.trim().removePrefix("v").removePrefix("V")
    }

    fun isNewerVersion(remote: String, current: String = BuildConfig.VERSION_NAME): Boolean {
        val rParts = parseVersionParts(remote)
        val cParts = parseVersionParts(current)
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    private fun parseVersionParts(version: String): List<Int> {
        val core = normalizeVersion(version).substringBefore("-")
        return core.split(".").map { it.toIntOrNull() ?: 0 }
    }

    suspend fun downloadApk(
        context: Context,
        downloadUrl: String,
        versionName: String,
        onProgress: (progress: Float, downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): ApiResult<File> = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        // 清理旧的缓存 APK
        updatesDir.listFiles()?.forEach { file ->
            if (file.isFile) runCatching { file.delete() }
        }

        val targetFile = File(updatesDir, "MUERZHI-Workbench-v$versionName.apk")
        val partFile = File(updatesDir, "MUERZHI-Workbench-v$versionName.apk.part")
        var conn: HttpURLConnection? = null

        try {
            var currentUrl = downloadUrl
            var redirects = 0
            while (redirects < 5) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15000
                    readTimeout = 30000
                    setRequestProperty("User-Agent", "MUERZHI-Workbench-Android/${BuildConfig.VERSION_NAME}")
                }
                val code = conn.responseCode
                if (code in 300..308) {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (location.isNullOrBlank()) {
                        return@withContext ApiResult.Error("下载重定向地址无效 ($code)")
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    return@withContext ApiResult.Error("下载安装包失败 ($code)", code)
                }
                break
            }

            if (redirects >= 5) {
                return@withContext ApiResult.Error("下载重定向次数过多")
            }
            val activeConn = conn ?: return@withContext ApiResult.Error("无法建立下载连接")
            val totalBytes = activeConn.contentLengthLong.coerceAtLeast(-1L)
            var downloaded = 0L

            BufferedInputStream(activeConn.inputStream, 16 * 1024).use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val progress = if (totalBytes > 0L) {
                            (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                        } else {
                            -1f
                        }
                        onProgress(progress, downloaded, totalBytes)
                    }
                    output.flush()
                }
            }

            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                return@withContext ApiResult.Error("保存安装包文件失败")
            }
            ApiResult.Success(targetFile)
        } catch (e: Exception) {
            runCatching { partFile.delete() }
            ApiResult.Error("下载失败：${e.localizedMessage ?: "网络异常"}")
        } finally {
            conn?.disconnect()
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun isApkSignatureCompatible(context: Context, apkFile: File): Boolean? {
        return runCatching {
            val pm = context.packageManager
            val installedDigests = getInstalledCertDigests(pm, context.packageName)
            val archiveInfo = getArchiveCertInfo(pm, apkFile.absolutePath) ?: return null
            if (archiveInfo.first != null && archiveInfo.first != context.packageName) {
                return false
            }
            val archiveDigests = archiveInfo.second
            if (installedDigests.isEmpty() || archiveDigests.isEmpty()) return null
            installedDigests.any { it in archiveDigests }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun getInstalledCertDigests(pm: PackageManager, pkgName: String): Set<String> {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    pkgName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                )
            } else {
                pm.getPackageInfo(pkgName, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        } else {
            pm.getPackageInfo(pkgName, PackageManager.GET_SIGNATURES)
        }
        return extractCertDigests(info)
    }

    @Suppress("DEPRECATION")
    private fun getArchiveCertInfo(pm: PackageManager, apkPath: String): Pair<String?, Set<String>>? {
        var info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkPath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                )
            } else {
                pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        } else {
            pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES)
        }
        var digests = extractCertDigests(info)
        if (digests.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val legacyInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkPath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNATURES.toLong()),
                )
            } else {
                pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES)
            }
            if (info == null) info = legacyInfo
            digests = extractCertDigests(legacyInfo)
        }
        if (info == null) return null
        return info.packageName to digests
    }

    @Suppress("DEPRECATION")
    private fun extractCertDigests(info: PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val signers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val si = info.signingInfo
            when {
                si == null -> info.signatures
                si.hasMultipleSigners() -> si.apkContentsSigners
                else -> si.signingCertificateHistory ?: si.apkContentsSigners
            }
        } else {
            info.signatures
        } ?: return emptySet()

        val md = MessageDigest.getInstance("SHA-256")
        return signers.map { sig ->
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    fun installApk(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

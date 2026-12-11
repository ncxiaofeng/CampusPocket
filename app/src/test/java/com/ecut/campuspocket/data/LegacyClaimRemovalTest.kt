package com.ecut.campuspocket.data

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 旧版 `cp_claim` **v1**（腾讯云 COS 预签名 + 阅后即焚 DELETE）已经彻底移除的静态护栏。
 *
 * 这条测试故意扫源码而不是反射：v1 的类已经被删掉，任何「又把它加回来」的改动
 * 都会在这里第一时间失败。同时它也防止 `SHA256withECDSAinP1363Format` 这种
 * 高版本 JVM / 高 API 才有的算法名被偷偷用回签名路径。
 */
class LegacyClaimRemovalTest {

    private val forbiddenMarkers = listOf(
        "myqcloud.com",
        "q-signature",
        "RemoteConfigClaimParser",
        "RemoteConfigClaimClient",
        "RemoteClaimMode",
        "\"cp_claim\":1",
        // 只在「代码里真的用这个算法名」时命中（文档里提到它不算违规）。
        "\"SHA256withECDSAinP1363Format\""
    )

    @Test
    fun `legacy cos presigned cp_claim v1 code is gone`() {
        val root = locateMainSourceRoot()
        assertTrue("找不到 main 源根：${File(".").absolutePath}", root.isDirectory)

        assertTrue(
            "旧版 v1 源文件仍然存在：${File(root, "RemoteConfigClaim.kt").absolutePath}",
            !File(root, "RemoteConfigClaim.kt").exists()
        )

        val violations = mutableListOf<String>()
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val text = file.readText()
                forbiddenMarkers.forEach { marker ->
                    if (text.contains(marker)) {
                        violations.add("${file.relativeTo(root)} -> $marker")
                    }
                }
            }

        assertTrue("旧版 v1 / 不可移植算法痕迹仍然存在：$violations", violations.isEmpty())
    }

    @Test
    fun `cp_claim v2 claim package exists and is wired`() {
        val root = locateMainSourceRoot()
        val claimPackage = File(root, "data/claim")
        assertTrue("缺少 cp_claim v2 数据层目录", claimPackage.isDirectory)
        listOf(
            "ClaimCrypto.kt",
            "ClaimDeviceKey.kt",
            "CpClaimV2Client.kt",
            "ClaimSessionStore.kt"
        ).forEach { name ->
            assertTrue("缺少 $name", File(claimPackage, name).isFile)
        }
        assertTrue(
            "AppContainer 未接入 v2 领取客户端",
            File(root, "AppContainer.kt").readText().contains("CpClaimV2Client")
        )
    }

    private fun locateMainSourceRoot(): File {
        val workingDirectory = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(
            File(workingDirectory, "src/main/java/com/ecut/campuspocket"),
            File(workingDirectory, "app/src/main/java/com/ecut/campuspocket"),
            File(workingDirectory.parentFile, "app/src/main/java/com/ecut/campuspocket")
        )
        return candidates.firstOrNull { it.isDirectory } ?: candidates.first()
    }
}
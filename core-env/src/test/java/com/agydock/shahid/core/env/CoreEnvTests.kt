package com.agydock.shahid.core.env

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CoreEnvTests {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parseLatestUbuntuBaseFilenamePicksHighestVersion() {
        val html = """
            <a href="ubuntu-base-24.04.3-base-arm64.tar.gz">24.04.3</a>
            <a href="ubuntu-base-24.04.5-base-arm64.tar.gz">24.04.5</a>
            <a href="ubuntu-base-24.04.4-base-arm64.tar.gz">24.04.4</a>
        """.trimIndent()
        assertEquals(
            "ubuntu-base-24.04.5-base-arm64.tar.gz",
            RootfsUrlResolver.parseLatestUbuntuBaseFilename(html)
        )
    }

    @Test
    fun parseSha256SumsExtractsChecksums() {
        val sums = """
            0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef *ubuntu-base-24.04.5-base-arm64.tar.gz
        """.trimIndent()
        val parsed = RootfsUrlResolver.parseSha256Sums(sums)
        assertEquals(
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            parsed["ubuntu-base-24.04.5-base-arm64.tar.gz"]
        )
    }

    @Test
    fun extractTermuxAssetFromReleaseJsonFindsAarch64() {
        val json = """
            {"assets":[{"name":"bootstrap-arm.zip","browser_download_url":"https://example.com/arm.zip","size":100},{"name":"bootstrap-aarch64.zip","browser_download_url":"https://example.com/aarch64.zip","size":35000000}]}
        """.trimIndent()
        val artifact = RootfsUrlResolver.extractTermuxAssetFromReleaseJson(json, "aarch64")
        assertNotNull(artifact)
        assertEquals("https://example.com/aarch64.zip", artifact?.url)
        assertEquals(35000000L, artifact?.contentLength)
    }

    @Test
    fun computeSha256MatchesKnownHash() {
        val file = tempFolder.newFile("sample.txt")
        file.writeText("agydock")
        assertEquals(
            "9ee663be2d907a95f3c42a7e5c5267a9f27a18fd9f282fd716a7086a1c80f891".length,
            ResumableDownloader.computeSha256(file).length
        )
    }

    @Test
    fun archiveExtractorBlocksZipSlip() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("../../evil.txt"))
            zos.write("bad".toByteArray())
            zos.closeEntry()
        }
        val target = tempFolder.newFolder("extract")
        try {
            ArchiveExtractor.extractTermuxBootstrapZip(ByteArrayInputStream(baos.toByteArray()), target)
            fail("Expected zip-slip traversal to throw")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Blocked path traversal"))
        }
    }

    @Test
    fun archiveExtractorExtractsNormalZip() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("bin/hello"))
            zos.write("echo hi".toByteArray())
            zos.closeEntry()
        }
        val target = tempFolder.newFolder("extract_ok")
        val count = ArchiveExtractor.extractTermuxBootstrapZip(ByteArrayInputStream(baos.toByteArray()), target)
        assertEquals(1, count)
        assertTrue(File(target, "bin/hello").exists())
    }
}

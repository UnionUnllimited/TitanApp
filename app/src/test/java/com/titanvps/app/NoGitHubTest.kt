package com.titanvps.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * What the Android app is made of names no GitHub: no link, request, header or comment in its own
 * sources and resources (downloaded binaries and flags are not ours to check here).
 */
class NoGitHubTest {

    @Test
    fun theAppsOwnSourcesNameNoGitHub() {
        val main = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .first { File(it, "AndroidManifest.xml").isFile }
        val texts = main.walkTopDown()
            .onEnter { it.name != "jniLibs" && it.name != "flags" }
            .filter { it.isFile && it.extension in setOf("kt", "java", "xml", "json", "md", "txt", "pro") }
            .toList()
        assertTrue(texts.size > 50)
        val hits = texts.filter { it.readText().contains("github", ignoreCase = true) }.map { it.relativeTo(main).path }
        assertEquals(emptyList<String>(), hits)
    }
}

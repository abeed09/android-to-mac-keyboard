package local.btkeyboard.project

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProjectPolicyTest {
    @Test
    fun manifestIsLocalHidOnly() {
        val manifest = projectFile("app/src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.permission.BLUETOOTH_CONNECT"))
        assertTrue(manifest.contains("android.permission.BLUETOOTH_ADVERTISE"))
        assertTrue(manifest.contains("android.permission.BLUETOOTH\""))
        assertTrue(manifest.contains("android:maxSdkVersion=\"30\""))
        assertFalse(manifest.contains("INTERNET"))
        assertFalse(manifest.contains("BLUETOOTH_SCAN"))
        assertFalse(manifest.contains("ACCESS_NETWORK_STATE"))
        assertFalse(manifest.contains("AccessibilityService"))
        val gradle = projectFile("app/build.gradle.kts").readText()
        assertTrue(gradle.contains("minSdk = 28"))
        assertTrue(gradle.contains("compileSdk = 37"))
        assertTrue(gradle.contains("targetSdk = 37"))
    }

    @Test
    fun backgroundKeyboardIsAConnectedDeviceForegroundService() {
        val manifest = projectFile("app/src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE\""))
        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE"))
        assertTrue(manifest.contains("android:name=\".service.KeyboardService\""))
        assertTrue(manifest.contains("android:foregroundServiceType=\"connectedDevice\""))
        assertTrue(manifest.contains("android:name=\".KeyboardApplication\""))
        // Not exported: only this app's own notification and bubble can drive the service.
        val service = manifest.substringAfter("android:name=\".service.KeyboardService\"").substringBefore("/>")
        assertTrue(service.contains("android:exported=\"false\""))
    }

    @Test
    fun sourcesDoNotSyncTheClipboardOrLogTypedTextApis() {
        val sources = projectFile("app/src/main").walkTopDown().filter { it.extension == "kt" || it.extension == "java" }
        val clipboardFiles = mutableListOf<String>()
        sources.forEach { file ->
            val text = file.readText()
            assertFalse(file.path, text.contains("setPrimaryClip"))
            assertFalse(file.path, text.contains("AccessibilityService"))
            assertFalse(file.path, text.contains("KEYCODE_PASTE"))
            assertFalse(file.path, text.contains("keycode="))
            if (text.contains("ClipboardManager")) clipboardFiles += file.name
        }
        assertEqualsOnlyClipboardAccess(clipboardFiles)
    }

    private fun assertEqualsOnlyClipboardAccess(files: List<String>) {
        assertTrue(files.toString(), files.size == 1 && files.single() == "ClipboardAccess.kt")
    }

    private fun projectFile(relative: String): File {
        val userDir = System.getProperty("user.dir") ?: error("user.dir is unset")
        val start = File(userDir).canonicalFile
        val root = listOfNotNull(start, start.parentFile).firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("Could not find the project root from $userDir")
        return File(root, relative)
    }
}

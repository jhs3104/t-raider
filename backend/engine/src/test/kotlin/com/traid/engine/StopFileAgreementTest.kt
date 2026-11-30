package com.traid.engine

import com.traid.trading.infra.adapter.StopFile
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** app, engine, 스크립트가 정지 파일 경로에서 서로 어긋나지 않는다. */
class StopFileAgreementTest {
    @TempDir lateinit var home: Path

    private val root: Path =
        generateSequence(Path.of("").toAbsolutePath()) {
            it.parent
        }.first { Files.exists(it.resolve("settings.gradle.kts")) }

    private fun run(script: String): Pair<Int, String> {
        val p =
            ProcessBuilder("bash", root.resolve("scripts/$script").toString())
                .redirectErrorStream(true)
                .also { it.environment()["HOME"] = home.toString() }
                .also { it.environment().remove("TRADING_STOP_FILE") }
                .start()
        val out = p.inputStream.bufferedReader().readText()
        return p.waitFor() to out
    }

    private fun unixOnly() = assumeTrue(!System.getProperty("os.name").lowercase().contains("win"))

    @Test
    fun theDefaultIsTheSameInTheEngineTheAppAndTheScripts() {
        unixOnly()
        val expected = home.resolve(".t-raider").resolve("STOP")
        // 엔진과 app은 같은 StopFile.resolve로 정하고, 비어 있으면 ${user.home}/.t-raider/STOP이다.
        val userHome = System.getProperty("user.home")
        assertEquals(Path.of(userHome, ".t-raider", "STOP"), StopFile.defaultPath())
        assertEquals(StopFile.defaultPath(), StopFile.resolve(""))
        assertEquals(StopFile.defaultPath(), StopFile.resolve(null))
        // 스크립트는 HOME 아래 같은 위치를 만들고, 출력한 경로가 그 파일이다.
        val (code, out) = run("engine-stop.sh")
        assertEquals(0, code, out)
        assertTrue(Files.exists(expected), out)
        assertTrue(out.contains(expected.toString()), "prints the resolved path: $out")
        val (code2, out2) = run("engine-resume.sh")
        assertEquals(0, code2, out2)
        assertTrue(!Files.exists(expected))
        assertTrue(out2.contains(expected.toString()))
    }

    @Test
    fun theServiceEnvFileWinsOverTheRepoEnvFileAndTildeIsExpandedLikeTheEngine() {
        unixOnly()
        Files.createDirectories(home.resolve(".t-raider"))
        Files.writeString(home.resolve(".t-raider/.env"), "OTHER=1\nTRADING_STOP_FILE=\"~/custom/STOP\"\n")
        val expected = home.resolve("custom/STOP")
        val (code, out) = run("engine-stop.sh")
        assertEquals(0, code, out)
        assertTrue(Files.exists(expected), out)
        // 엔진과 app도 같은 값을 같은 경로로 푼다(홈은 user.home).
        assertEquals(Path.of(System.getProperty("user.home"), "custom/STOP"), StopFile.resolve("~/custom/STOP"))
        assertEquals(Path.of("/var/stop"), StopFile.resolve("/var/stop"))
        run("engine-resume.sh")
        assertTrue(!Files.exists(expected))
    }

    @Test
    fun bothConfigFilesMapTheSameVariableAndTheScriptsDocumentTheSameDefault() {
        val engineYml = Files.readString(root.resolve("backend/engine/src/main/resources/application.yml"))
        val appYml = Files.readString(root.resolve("backend/app/src/main/resources/application.yml"))
        assertTrue(engineYml.contains("stop-file: \${TRADING_STOP_FILE:}"))
        assertTrue(appYml.contains("stop-file: \${TRADING_STOP_FILE:}"))
        val lib = Files.readString(root.resolve("scripts/stop-file.sh"))
        val libPs = Files.readString(root.resolve("scripts/stop-file.ps1"))
        assertTrue(lib.contains("\$HOME/.t-raider/STOP") && lib.contains("TRADING_STOP_FILE"))
        assertTrue(libPs.contains(".t-raider/STOP") && libPs.contains("TRADING_STOP_FILE"))
        for (name in listOf(
            "engine-stop.sh",
            "engine-resume.sh",
        )) {
            assertTrue(Files.readString(root.resolve("scripts/$name")).contains("resolve_stop_file"))
        }
        for (name in listOf(
            "engine-stop.ps1",
            "engine-resume.ps1",
        )) {
            assertTrue(Files.readString(root.resolve("scripts/$name")).contains("Resolve-StopFile"))
        }
    }
}

package com.traid.build.evals

import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/**
 * 저장소 루트에서 본 '/' 경로에 맞추는 glob. `**`는 폴더를 건너고 `*`·`?`는 한 폴더 안에서만 맞춘다.
 * java.nio의 glob은 Windows에서 구분자를 다르게 다루므로 쓰지 않는다(Windows와 macOS에서 같아야 한다).
 */
class Glob(
    private val pattern: String,
) {
    private val regex = toRegex(pattern)

    fun matches(relativePath: String): Boolean = regex.matches(relativePath)

    /** Gradle 산출물(build.gradle.kts·settings.gradle.kts 옆의 build), .gradle, node_modules, .git, .claude/worktrees 아래는 보지 않는다. */
    fun files(root: Path): List<Path> {
        val literal = pattern.split('/').takeWhile { seg -> seg.none { it == '*' || it == '?' } }
        val start = literal.fold(root) { p, seg -> p.resolve(seg) }
        if (start.isRegularFile()) return if (matches(rel(root, start))) listOf(start) else emptyList()
        if (!start.isDirectory()) return emptyList()
        val found = mutableListOf<Path>()
        Files.walkFileTree(
            start,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(
                    dir: Path,
                    attrs: BasicFileAttributes,
                ): FileVisitResult =
                    if (dir != start && skipped(root, dir)) {
                        FileVisitResult.SKIP_SUBTREE
                    } else {
                        FileVisitResult.CONTINUE
                    }

                override fun visitFile(
                    file: Path,
                    attrs: BasicFileAttributes,
                ): FileVisitResult {
                    if (attrs.isRegularFile && matches(rel(root, file))) found.add(file)
                    return FileVisitResult.CONTINUE
                }
            },
        )
        return found.sortedBy { rel(root, it) }
    }

    private fun skipped(
        root: Path,
        dir: Path,
    ): Boolean =
        dir.name in SKIPPED_DIRS ||
            rel(root, dir) == ".claude/worktrees" ||
            (dir.name == "build" && GRADLE_SCRIPTS.any { Files.exists(dir.resolveSibling(it)) })

    private fun rel(
        root: Path,
        p: Path,
    ): String = root.relativize(p).toString().replace('\\', '/')

    companion object {
        private val SKIPPED_DIRS = setOf(".git", ".gradle", "node_modules")
        private val GRADLE_SCRIPTS = listOf("build.gradle.kts", "settings.gradle.kts")

        fun toRegex(glob: String): Regex {
            val sb = StringBuilder()
            var i = 0
            while (i < glob.length) {
                when {
                    glob.startsWith("**/", i) -> {
                        sb.append("(?:.*/)?")
                        i += 3
                    }
                    glob.startsWith("**", i) -> {
                        sb.append(".*")
                        i += 2
                    }
                    glob[i] == '*' -> {
                        sb.append("[^/]*")
                        i++
                    }
                    glob[i] == '?' -> {
                        sb.append("[^/]")
                        i++
                    }
                    else -> {
                        sb.append(Regex.escape(glob[i].toString()))
                        i++
                    }
                }
            }
            return Regex(sb.toString())
        }
    }
}

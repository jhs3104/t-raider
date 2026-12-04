package com.traid.build.evals

import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readText

/** evals/cases의 케이스 하나를 확인한 결과(ADR-0036). failures가 비면 기계가 볼 수 있는 부분은 통과다. */
data class CaseResult(
    val file: String,
    val id: String,
    val kind: String,
    val claim: String,
    val failures: List<String>,
    val pending: String? = null,
) {
    val adr: String get() = ID.matchEntire(id)?.groupValues?.get(1) ?: "?"

    val status: String
        get() =
            when {
                failures.isNotEmpty() -> "fail"
                kind == "design" && pending != null -> "pending ($pending)"
                kind == "design" -> "design: reviewer"
                else -> "pass"
            }

    companion object {
        val ID = Regex("""(ADR-(\d{4}))#[a-z0-9-]+""")
    }
}

/**
 * evals/cases/(아래 모든 폴더)/(이름).yml을 읽어 형식과 기계로 볼 수 있는 사실을 확인한다(ADR-0036).
 * test 케이스는 테스트가 "있다"까지만 본다. 통과는 ./gradlew check의 테스트 작업이 보장한다.
 */
class EvalChecker(
    private val root: Path,
) {
    private val testIndex: Map<String, List<Path>> by lazy { indexTestSources() }
    private val rules: Any? by lazy { yaml().load<Any?>(root.resolve(RULES_FILE).readText()) }

    fun run(): List<CaseResult> {
        val dir = root.resolve(CASES_DIR)
        val files =
            if (dir.isDirectory()) {
                Files.walk(dir).use { s -> s.filter { it.isRegularFile() && it.name.endsWith(".yml") }.toList() }.sortedBy { rel(it) }
            } else {
                emptyList()
            }
        val results = files.map { check(it) }
        val counts = results.groupingBy { it.id }.eachCount()
        return results.map { r ->
            if ((counts[r.id] ?: 0) > 1 && CaseResult.ID.matches(r.id)) {
                val others = results.filter { it.id == r.id && it.file != r.file }.joinToString { it.file }
                r.copy(failures = r.failures + "duplicate id, also in $others")
            } else {
                r
            }
        }
    }

    private fun check(file: Path): CaseResult {
        val path = rel(file)
        val doc =
            try {
                yaml().load<Any?>(file.readText())
            } catch (e: Exception) {
                return CaseResult(path, path, "?", "", listOf("unreadable YAML: ${e.message?.lineSequence()?.firstOrNull()}"))
            }
        if (doc !is Map<*, *>) return CaseResult(path, path, "?", "", listOf("a case is a YAML map"))

        val failures = mutableListOf<String>()
        for (key in doc.keys) if (key !in FIELDS) failures += "unknown field '$key' (allowed: ${FIELDS.joinToString()})"
        for (key in REQUIRED) if (doc[key] == null) failures += "missing field '$key'"

        val id = doc["id"]?.toString() ?: path
        val kind = doc["kind"]?.toString() ?: "?"
        val claim = doc["claim"]?.toString()?.trim() ?: ""
        val pending = if (doc.containsKey("pending")) doc["pending"]?.toString()?.trim() ?: "" else null
        if (pending != null && kind != "design") failures += "pending is only for design cases, this is kind '$kind'"
        if (pending != null && pending.isEmpty()) failures += "pending names the stage that will build it"
        val match = CaseResult.ID.matchEntire(id)
        if (doc["id"] != null && match == null) failures += "id '$id' must look like ADR-0000#lower-case-name"
        if (match != null) {
            val folder = "adr-${match.groupValues[2]}"
            if (file.parent.name != folder) failures += "case for ${match.groupValues[1]} must be in $CASES_DIR/$folder/"
        }

        doc["source"]?.toString()?.let { source ->
            if (!root.resolve(source).isRegularFile()) failures += "source '$source' does not exist"
            val adrNumber = match?.groupValues?.get(2)
            if (adrNumber != null && source.startsWith("docs/adr/") && !source.removePrefix("docs/adr/").startsWith("$adrNumber-")) {
                failures += "source '$source' is not ADR-$adrNumber"
            }
        }

        val check = doc["check"]
        if (check != null) {
            when (kind) {
                "test" -> failures += checkTests(check)
                "static" -> failures += checkStatic(check)
                "design" -> failures += checkRubric(check)
                "?" -> {}
                else -> failures += "unknown kind '$kind' (test, static, design)"
            }
        }
        return CaseResult(path, id, kind, claim, failures, pending?.ifEmpty { null })
    }

    private fun checkTests(check: Any): List<String> {
        val names = check as? List<*> ?: return listOf("a test case's check is a list of \"ClassName.methodName\"")
        if (names.isEmpty()) return listOf("a test case's check names at least one test")
        return names.mapNotNull { entry ->
            val name = entry?.toString() ?: ""
            val cls = name.substringBefore('.', "")
            val method = name.substringAfter('.', "")
            when {
                cls.isEmpty() || method.isEmpty() -> "test '$name' is not ClassName.methodName"
                testIndex[cls].isNullOrEmpty() -> "test class $cls (for $name) not found under ${TEST_ROOTS.joinToString()}"
                testIndex.getValue(cls).none { declares(it, method) } -> "test $name not found: $cls.kt has no fun $method("
                else -> null
            }
        }
    }

    private fun declares(
        file: Path,
        method: String,
    ): Boolean {
        val text = file.readText()
        val q = Regex.escape(method)
        return Regex("""fun\s+(`$q`|$q)\s*\(""").containsMatchIn(text)
    }

    private fun checkStatic(check: Any): List<String> {
        val entries = check as? List<*> ?: return listOf("a static case's check is a list of { type: ... } maps")
        if (entries.isEmpty()) return listOf("a static case's check has at least one entry")
        return entries.flatMapIndexed { i, e ->
            val entry = e as? Map<*, *> ?: return@flatMapIndexed listOf("check[$i] is not a map")
            when (val type = entry["type"]?.toString()) {
                "rules" -> checkRules(i, entry)
                "forbidden" -> checkForbidden(i, entry)
                "exists" -> checkExists(i, entry)
                else -> listOf("check[$i] has unknown type '$type' (rules, forbidden, exists)")
            }
        }
    }

    private fun checkRules(
        i: Int,
        entry: Map<*, *>,
    ): List<String> {
        val path = entry["path"]?.toString() ?: return listOf("check[$i] rules needs 'path'")
        if (!entry.containsKey("equals")) return listOf("check[$i] rules $path needs 'equals' (null is allowed)")
        var node: Any? = rules
        for (key in path.split('.')) {
            val map = node as? Map<*, *>
            if (map == null || !map.containsKey(key)) return listOf("rules $path is not in $RULES_FILE")
            node = map[key]
        }
        val expected = entry["equals"]
        return if (same(node, expected)) emptyList() else listOf("rules $path is ${show(node)} in $RULES_FILE, case expects ${show(expected)}")
    }

    private fun same(
        a: Any?,
        b: Any?,
    ): Boolean =
        when {
            a is Number && b is Number -> BigDecimal(a.toString()).compareTo(BigDecimal(b.toString())) == 0
            a is List<*> && b is List<*> -> a.size == b.size && a.indices.all { same(a[it], b[it]) }
            else -> a == b
        }

    private fun show(v: Any?): String = if (v is String) "\"$v\"" else v.toString()

    private fun checkForbidden(
        i: Int,
        entry: Map<*, *>,
    ): List<String> {
        val glob = entry["glob"]?.toString() ?: return listOf("check[$i] forbidden needs 'glob'")
        val text = entry["text"]?.toString()
        if (text.isNullOrEmpty()) return listOf("check[$i] forbidden needs 'text'")
        val except = (entry["except"] as? List<*>)?.map { Glob(it.toString()) } ?: emptyList()
        val files = Glob(glob).files(root).filter { f -> except.none { it.matches(rel(f)) } }
        if (files.isEmpty()) return listOf("forbidden glob '$glob' matches no files")
        val hits = files.filter { String(Files.readAllBytes(it), Charsets.UTF_8).contains(text) }.map { rel(it) }
        return if (hits.isEmpty()) emptyList() else listOf("forbidden text \"$text\" found in ${hits.joinToString()}")
    }

    private fun checkExists(
        i: Int,
        entry: Map<*, *>,
    ): List<String> {
        val path = entry["path"]?.toString() ?: return listOf("check[$i] exists needs 'path'")
        return if (Files.exists(root.resolve(path))) emptyList() else listOf("'$path' does not exist")
    }

    private fun checkRubric(check: Any): List<String> {
        val names = (check as? List<*>)?.map { it.toString() } ?: listOf(check.toString())
        if (names.isEmpty()) return listOf("a design case's check names a rubric under $RUBRICS_DIR/")
        return names.mapNotNull { name ->
            when {
                !name.startsWith("$RUBRICS_DIR/") -> "rubric '$name' must be under $RUBRICS_DIR/"
                !root.resolve(name).isRegularFile() -> "rubric '$name' does not exist"
                else -> null
            }
        }
    }

    private fun indexTestSources(): Map<String, List<Path>> =
        TEST_ROOTS
            .flatMap { Glob("$it/**/*.kt").files(root) }
            .groupBy { it.name.removeSuffix(".kt") }

    private fun rel(p: Path): String = root.relativize(p).toString().replace('\\', '/')

    private fun yaml() = Yaml(SafeConstructor(LoaderOptions()))

    companion object {
        const val CASES_DIR = "evals/cases"
        const val RUBRICS_DIR = "evals/rubrics"
        const val RULES_FILE = "backend/infra/src/main/resources/trading-rules.yml"
        val TEST_ROOTS = listOf("backend/*/src/test/kotlin", "buildSrc/src/test/kotlin")
        private val REQUIRED = listOf("id", "claim", "source", "kind", "check")
        private val FIELDS = REQUIRED + listOf("note", "pending")
    }
}

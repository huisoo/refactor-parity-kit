import com.fasterxml.jackson.core.StreamReadFeature
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.json.JsonMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.*
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import kotlin.system.exitProcess

private val mapper = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build()
private val sha = Regex("[0-9a-f]{40}|[0-9a-f]{64}")
private val safe = Regex("[A-Za-z0-9_-]{1,64}")
private const val version = "0.1.0"
private const val limit = 1_048_576
private class Invalid(message: String) : IllegalArgumentException(message)
private fun expect(valid: Boolean, message: String) { if (!valid) throw Invalid(message) }
private data class Case(val id: String, val target: String, val status: Int, val ignore: List<String>)
private data class Response(val status: Int, val body: JsonNode)
private data class Outcome(val id: String, val state: String, val changes: List<String> = emptyList())
private fun digest(data: ByteArray) =
    MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
private fun read(path: Path) = Files.newInputStream(path).use {
    it.readNBytes(limit + 1).also { b -> expect(b.size <= limit, "Input exceeds 1 MiB.") }
}
private fun writeNew(path: Path, data: ByteArray, privateFile: Boolean) {
    expect(data.size <= limit, "Output exceeds 1 MiB.")
    if (privateFile && path.fileSystem.supportedFileAttributeViews().contains("posix")) {
        val attrs = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
        Files.newByteChannel(path, setOf(WRITE, CREATE_NEW), attrs).use {
            val buf = ByteBuffer.wrap(data)
            while (buf.hasRemaining()) it.write(buf)
        }
    } else Files.write(path, data, CREATE_NEW)
}
private fun request(origin: URI, client: HttpClient, c: Case): Response {
    val url = URI(origin.toString().trimEnd('/') + c.target)
    expect(url.host == origin.host && url.port == origin.port && url.scheme == origin.scheme, "Invalid origin.")
    val req = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(5)).header("Accept", "application/json").GET().build()
    val res = client.send(req, HttpResponse.BodyHandlers.ofByteArray())
    val status = res.statusCode()
    if (status != c.status) return Response(status, mapper.nullNode())
    expect(res.body().size <= limit, "Response exceeds 1 MiB.")
    val parsed = if (res.body().isEmpty() && status in listOf(204, 205)) mapper.nullNode()
        else mapper.readTree(res.body())?.takeUnless { it.isMissingNode }
            ?: throw Invalid("Expected a JSON response.")
    val body = parsed.deepCopy<JsonNode>()
    for (p in c.ignore) {
        val i = p.lastIndexOf('/')
        val parent = body.at(p.substring(0, i))
        expect(!parent.isArray, "Ignoring array elements is unsupported.")
        if (parent is ObjectNode) parent.remove(p.substring(i + 1).replace("~1", "/").replace("~0", "~"))
    }
    return Response(status, body)
}
private fun diff(a: JsonNode?, b: JsonNode?, path: String, changes: MutableList<String>) {
    if (a == b || changes.size >= 100) return
    val key = path.take(160).map { if (it.isLetterOrDigit() || it in "/_~.-") it else '?' }.joinToString("")
    fun note(kind: String) { changes.add((key.ifEmpty { "(root)" }) + ": " + kind) }
    when {
        a == null -> note("added")
        b == null -> note("removed")
        a.nodeType != b.nodeType -> note("type changed (" + a.nodeType + " → " + b.nodeType + ")")
        a.isObject -> (a.fieldNames().asSequence().toSet() + b.fieldNames().asSequence().toSet()).sorted().forEach {
            diff(a.get(it), b.get(it), path + "/" + it.replace("~", "~0").replace("/", "~1"), changes)
        }
        a.isArray -> (0 until maxOf(a.size(), b.size())).forEach {
            diff(a.get(it), b.get(it), path + "/" + it, changes)
        }
        else -> note("value changed")
    }
}
private val help = """
refactor-parity-kit 0.1.0 (loopback GET / JSON)
capture --base URL --cases FILE --commit SHA --out BASELINE.json
compare --base URL --cases FILE --commit SHA --baseline BASELINE.json --out REPORT.md
Exit codes: 0 captured/all match, 1 difference, 2 inconclusive/invalid.
""".trimIndent()

private fun run(args: Array<String>): Int {
    if (args.isEmpty() || args.contentEquals(arrayOf("--help"))) { println(help); return 0 }
    val command = args.first()
    expect(command == "capture" || command == "compare", "Expected capture or compare.")
    val groups = args.drop(1).chunked(2)
    expect(groups.all { it.size == 2 }, "Flag is missing a value.")
    val options = groups.associate { it[0] to it[1] }
    val required = setOf("--base", "--cases", "--commit", "--out") +
        if (command == "compare") setOf("--baseline") else emptySet()
    expect(options.keys == required && groups.size == options.size, "Invalid flags; see --help.")
    fun arg(k: String) = options.getValue("--" + k)
    val commit = arg("commit")
    expect(sha.matches(commit), "Provide a full lowercase commit SHA.")
    val base = URI(arg("base"))
    expect(base.scheme == "http" && base.host in listOf("localhost", "127.0.0.1", "[::1]") &&
        base.rawUserInfo == null && base.rawQuery == null && base.rawFragment == null &&
        base.rawPath in listOf("", "/"), "This prototype only accepts loopback HTTP origins.")
    val raw = read(Path.of(arg("cases")))
    val config = mapper.readTree(raw)
    val fixture = config.path("fixture").asText()
    val list = config.path("cases")
    expect(safe.matches(fixture) && list.isArray && list.size() in 1..40, "Invalid fixture label or case count.")
    val cases = list.map {
        val id = it.path("id").asText()
        val target = it.path("path").asText()
        val status = it.path("expected_status")
        val ignore = it.path("ignore")
        val u = URI(target)
        expect(safe.matches(id) && target.startsWith("/") && !target.startsWith("//") &&
            u.rawAuthority == null && u.rawFragment == null &&
            status.isIntegralNumber && status.canConvertToInt() && (status.asInt() in 200..299 || status.asInt() in 400..499),
            "Invalid case ID, path, or expected_status.")
        expect(ignore.isMissingNode || (ignore.isArray && ignore.size() <= 30 &&
            ignore.all { p -> p.isTextual && p.asText().matches(Regex("(/([^/~]|~[01])*)+")) }), "Invalid ignore list.")
        Case(id, target, status.asInt(), ignore.map { p -> p.asText() })
    }
    expect(cases.distinctBy { it.id }.size == cases.size, "Case IDs must be unique.")
    val hash = digest(raw)
    val path = Path.of(arg("out"))
    expect(!Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS), "Output already exists; choose a new file.")
    val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(3))
        .proxy(HttpClient.Builder.NO_PROXY).build()
    if (command == "capture") {
        val snapshot = mapper.createObjectNode().put("format", version).put("commit", commit)
            .put("cases_sha256", hash).put("fixture", fixture).put("captured_at", Instant.now().toString())
        val responses = snapshot.putObject("responses")
        for (c in cases) {
            val r = try { request(base, client, c) } catch (_: Exception) { throw Invalid("Capture failed: " + c.id) }
            expect(r.status == c.status, "Unexpected baseline status: " + c.id)
            responses.putObject(c.id).put("status", r.status).set<JsonNode>("body", r.body)
        }
        writeNew(path, mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(snapshot), true)
        println("Captured " + cases.size + " cases.")
        return 0
    }
    val baselineBytes = read(Path.of(arg("baseline")))
    val saved = mapper.readTree(baselineBytes)
    val old = saved.path("commit").asText()
    expect(saved.path("format").asText() == version && sha.matches(old), "Invalid baseline format or commit.")
    val previous = saved.path("responses")
    val sameInputs = saved.path("cases_sha256").asText() == hash && saved.path("fixture").asText() == fixture &&
        previous.isObject && previous.fieldNames().asSequence().toSet() == cases.map { it.id }.toSet()
    val outcomes = cases.map { c ->
        val oldCase = previous.path(c.id)
        if (!sameInputs || !oldCase.has("body") || oldCase.path("status").asInt() != c.status)
            Outcome(c.id, "INCONCLUSIVE", listOf("Baseline cases or fixture label differ."))
        else {
            val r = try { request(base, client, c) } catch (_: Exception) { null }
            when {
                r == null -> Outcome(c.id, "INCONCLUSIVE", listOf("Request failed or response was not comparable."))
                r.status != c.status -> Outcome(c.id, "DIFF", listOf("HTTP " + c.status + " → " + r.status))
                else -> {
                    val changes = mutableListOf<String>()
                    diff(oldCase.get("body"), r.body, "", changes)
                    if (changes.size == 100) changes.add("Limited to the first 100 changes.")
                    if (changes.isEmpty()) Outcome(c.id, "MATCH") else Outcome(c.id, "DIFF", changes)
                }
            }
        }
    }
    val counts = listOf("MATCH", "DIFF", "INCONCLUSIVE").map { s -> outcomes.count { it.state == s } }
    val summary = "${counts[0]} match · ${counts[1]} diff · ${counts[2]} inconclusive"
    val report = buildString {
        appendLine("# Refactor parity report")
        appendLine(); appendLine(summary); appendLine()
        appendLine("- Baseline commit (supplied): " + old)
        appendLine("- Candidate commit (supplied): " + commit)
        appendLine("- Fixture label (supplied): " + fixture)
        appendLine("- Cases SHA-256: " + hash)
        appendLine("- Baseline SHA-256: " + digest(baselineBytes))
        appendLine("- Tool: " + version + " · Compared at: " + Instant.now())
        appendLine()
        for (outcome in outcomes) {
            appendLine("## " + outcome.id + " — " + outcome.state)
            outcome.changes.forEach { appendLine("- " + it) }
            appendLine()
        }
        appendLine("Only listed cases were compared. Values omitted; review field names before sharing.")
    }
    writeNew(path, report.toByteArray(), false)
    println(summary)
    return if (counts[2] > 0) 2 else if (counts[1] > 0) 1 else 0
}
fun main(args: Array<String>) {
    try { exitProcess(run(args)) }
    catch (e: Invalid) { System.err.println("Incomplete: " + e.message); exitProcess(2) }
    catch (_: Exception) {
        System.err.println("Incomplete: invalid JSON, URI, or file operation. No successful result recorded.")
        exitProcess(2)
    }
}

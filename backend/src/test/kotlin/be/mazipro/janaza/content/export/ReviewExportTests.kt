package be.mazipro.janaza.content.export

import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.content.CaseFiles.CHECKLIST
import be.mazipro.janaza.content.CaseFiles.UNDECIDED
import be.mazipro.janaza.content.Checklist
import be.mazipro.janaza.content.ContentCase
import be.mazipro.janaza.content.ContentKind
import be.mazipro.janaza.content.ContentRulesTests.Companion.VALID
import be.mazipro.janaza.content.REPOSITORY_CONTENT
import be.mazipro.janaza.content.YamlResult
import be.mazipro.janaza.content.readYaml
import be.mazipro.janaza.content.toModel
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Clock
import java.time.ZoneOffset
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The exportChecklistReview command (M1-05; sprint 3 spec, part D.5): its pages, its arguments and its exit codes. */
class ReviewExportTests {
    @TempDir
    lateinit var dir: Path

    private val clock = Clock.fixed(TEST_NOW, ZoneOffset.UTC)

    private fun run(
        vararg args: String,
        at: Clock = clock,
    ): Pair<Int, List<String>> {
        val lines = mutableListOf<String>()
        val code = exportChecklistReview(args.toList(), at) { lines += it }
        return code to lines
    }

    /** Exports [case] into dir/review and returns the page of the checklist at [path] in content/. */
    private fun page(
        case: ContentCase,
        path: String = CHECKLIST,
        vararg args: String,
    ): String {
        val content = case.writeTo(dir.resolve("content"))
        val (code, lines) = run("--content=$content", "--out=${dir.resolve("review")}", *args)
        assertEquals(0, code, "$lines")
        val bytes = content.resolve(path).readBytes()
        val stem = path.substringAfterLast('/').removeSuffix(".yaml")
        return dir.resolve("review/$stem-${sha256(bytes).take(16)}.html").readText()
    }

    @Test
    fun `M1-05 writes one page per checklist, named after its file and its fingerprint, and exits with 0`() {
        val content = VALID.writeTo(dir.resolve("content"))
        val out = dir.resolve("review")

        val (code, lines) = run("--content=$content", "--out=$out")

        val names = listOf(CHECKLIST, UNDECIDED).map { path -> "${stem(path)}-${sha256(content.resolve(path).readBytes()).take(16)}.html" }
        assertEquals(0, code)
        assertEquals(names.sorted(), out.listDirectoryEntries().map { it.name }.sorted())
        assertEquals(names.map { "wrote ${out.resolve(it)}" } + "2 pages in $out", lines)
    }

    @Test
    fun `M1-05 escapes every content string, in the text and in the attributes`() {
        val page =
            page(
                VALID
                    .edit(CHECKLIST, "Fictif première ligne du détail.", "Fictif détail <script>alert(1)</script> & \"guillemets\".")
                    .edit(CHECKLIST, "url: https://www.example.org/page-regionale", "url: https://www.example.org/a\"<b>"),
            )

        assertTrue("Fictif détail &lt;script&gt;alert(1)&lt;/script&gt; &amp; &quot;guillemets&quot;." in page, page)
        assertTrue("href=\"https://www.example.org/a&quot;&lt;b&gt;\"" in page, page)
        assertFalse("<script" in page)
        assertFalse("<b>" in page)
    }

    @Test
    fun `M1-05 N10 shows each step in order with its id, its texts in French, its sources in full and its verification`() {
        val page =
            page(
                VALID.edit(
                    CHECKLIST,
                    "verified_at: 2026-10-28\n    to_verify:\n      ask:\n        kind: INTERCOMMUNALE",
                    "verified_at: 2026-05-05\n    to_verify:\n      ask:\n        kind: INTERCOMMUNALE",
                ),
            )
        val checklist = checklistOf(VALID.text(CHECKLIST))

        val ids = checklist.steps.map { "· ${it.id}" }
        assertEquals(ids, ids.sortedBy { page.indexOf(it) })
        ids.forEach { assertTrue(it in page, it) }
        checklist.steps
            .flatMap { it.sources }
            .mapNotNull { it.url }
            .forEach { url -> assertTrue(">$url</a>" in page, url) }
        listOf(
            "<h1>Bruxelles — inhumation en Belgique</h1>",
            "Statut du fichier : publiée dans l&#39;application",
            "Générée le</dt><dd>2 novembre 2026 à 09:00 (heure de Bruxelles)",
            "Merci de vérifier chaque étape. Notez vos remarques dans la case prévue.",
            "<p class=\"moment\">Maintenant</p>",
            "<p class=\"text\">Fictif première ligne du détail.\nFictif deuxième ligne du détail.</p>",
            "Seulement pour un décès</dt><dd>à domicile, ailleurs",
            "<li>Remis à la famille : Fictif attestation de décès</li>",
            "<p>De 0\u00a0€ à 100\u00a0€</p>",
            "<p>2\u202f000\u00a0€</p>",
            "<p>Gratuit</p>",
            "<p>Non publié : à demander</p>",
            "Boutons « Appeler » de l&#39;étape</dt><dd>une pompe funèbre</dd>",
            "Boutons « Appeler » de l&#39;étape</dt><dd>la commune du décès ; Commune Fictif d&#39;Anderlecht ; " +
                "Consulat Fictif de test</dd>",
            "À vérifier auprès de</dt><dd>Intercommunale Fictif d&#39;inhumation",
            "À vérifier auprès de</dt><dd>Cimetière Fictif de test",
            "Vérifiée le</dt><dd>28 octobre 2026</dd>",
            "Vérifiée le</dt><dd>5 mai 2026<p class=\"warning\">Attention : vérifiée il y a plus de 180 jours.</p>",
            "<div class=\"remarks\"><p>Remarques</p></div>",
            "<h2>Accord</h2>",
            "Fonction de la personne qui relit (pas son nom)",
        ).forEach { assertTrue(it in page, it) }
        assertEquals(checklist.steps.size + 1, Regex("class=\"remarks\"").findAll(page).count(), "a box per step and one for the summary")
    }

    @Test
    fun `M1-05 N11 names a reviewer only with its consent, and shows no NL, AR nor TR text`() {
        // Placeholders in Latin letters for the AR and TR drafts: never Arabic nor Turkish text (CLAUDE.md).
        val page =
            page(
                VALID.edit(
                    CHECKLIST,
                    "fr_hash: \"fedc910fb0532be4\"\n      ar: { status: a_traduire }\n      tr: { status: a_traduire }",
                    "fr_hash: \"fedc910fb0532be4\"\n" +
                        "      ar: { status: a_relire, text: MARQUEUR AR FICTIF, fr_hash: \"fedc910fb0532be4\" }\n" +
                        "      tr: { status: a_relire, text: MARQUEUR TR FICTIF, fr_hash: \"fedc910fb0532be4\" }",
                ),
            )

        assertTrue("Relue par Pompes funèbres Fictif, une pompe funèbre partenaire, le 28 octobre 2026" in page, page)
        assertTrue("Relue par une mosquée partenaire le 28 octobre 2026" in page, page)
        assertTrue("Relu par Pompes funèbres Fictif, une pompe funèbre partenaire, le 28 octobre 2026" in page, page)
        listOf("Mosquée Fictif", "Association Fictif", "Fictief", "Gemeente", "Begraafplaats", "MARQUEUR").forEach {
            assertFalse(it in page, it)
        }
    }

    @Test
    fun `M1-05 the page holds the fingerprint of its file and the commit, and loads nothing from outside`() {
        val commit = "6a3a2a3f0e1d2c3b4a5968778695a4b3c2d1e0f9"
        val page = page(VALID, CHECKLIST, "--commit=$commit")
        val sha256 = sha256(VALID.text(CHECKLIST).toByteArray())

        assertTrue("Version à relire</dt><dd>empreinte <code>$sha256</code>" in page, page)
        assertTrue("Version relue</dt><dd><code>$sha256</code>" in page, page)
        assertTrue("Commit</dt><dd><code>$commit</code>" in page, page)
        assertTrue(page.startsWith("<!DOCTYPE html>\n<html lang=\"fr\"><head><meta charset=\"utf-8\">"))
        // The browser decodes the attribute value back to default-src 'none'; style-src 'unsafe-inline'.
        assertTrue("content=\"default-src &#39;none&#39;; style-src &#39;unsafe-inline&#39;\"" in page, page)
        listOf("<script", "<link", "src=", "<img", "<iframe", "<object", "<embed", "@import", "url(", "@font-face", "http://").forEach {
            assertFalse(it in page, it)
        }
        Regex("https://[^\"<\\s]+").findAll(page).forEach { url ->
            assertTrue("href=\"${url.value}\"" in page || ">${url.value}</a>" in page, "${url.value} is only a link")
        }
    }

    @Test
    fun `M1-05 a page without a summary, and a page of a step never reviewed`() {
        val page = page(VALID, UNDECIDED)

        assertTrue("<h1>Bruxelles — destination pas encore décidée</h1>" in page, page)
        assertFalse("<h2>Résumé</h2>" in page)
        assertTrue("Relectures précédentes</dt><dd>Pas encore relue.</dd>" in page, page)
    }

    @Test
    fun `M1-05 exits with 1 and writes nothing when the content has an error`() {
        val content = VALID.edit(CHECKLIST, "moment: WITHIN_72H", "moment: NOW").writeTo(dir.resolve("content"))
        val out = dir.resolve("review")

        val (code, lines) = run("--content=$content", "--out=$out")

        assertEquals(1, code)
        assertEquals(
            listOf(
                "content/$CHECKLIST: /steps/2/moment: goes back in time: the moments are NOW, WITHIN_24H, WITHIN_72H, AFTER [step-order]",
                "1 error in the content: no page written",
            ),
            lines,
        )
        assertFalse(Files.exists(out))
    }

    @Test
    fun `M1-05 exits with 2 on an unknown argument, a missing folder, an output that is a file or a malformed commit`() {
        val content = VALID.writeTo(dir.resolve("content"))
        val file = Files.writeString(dir.resolve("a-file"), "Fictif")

        listOf(
            arrayOf("--content=$content", "--pdf"),
            arrayOf("--content=${dir.resolve("missing")}"),
            arrayOf("--content=$content", "--out=$file"),
            arrayOf("--content=$content", "--commit=HEAD"),
            arrayOf("--content=$content", "--commit=6a3a2a"),
            arrayOf("--content=${VALID.writeTo(dir.resolve("no-schemas")).also { it.resolve("schema").toFile().deleteRecursively() }}"),
        ).forEach { args ->
            val (code, lines) = run(*if (args.any { it.startsWith("--out=") }) args else args + "--out=${dir.resolve("never")}")
            assertEquals(2, code, args.joinToString())
            assertTrue(lines.first().startsWith("error: "), "$lines")
            assertEquals(EXPORT_USAGE, lines.last())
        }
        assertFalse(Files.exists(dir.resolve("never")))
    }

    @Test
    fun `M1-05 M1-02 exports the checklists of the repository, the burial and the three repatriations, without error`() {
        val out = dir.resolve("review")

        val (code, lines) = run("--content=$REPOSITORY_CONTENT", "--out=$out", at = Clock.systemUTC())

        assertEquals(0, code, "$lines")
        listOf("bxl-inhumation", "bxl-rapatriement-ma", "bxl-rapatriement-tr", "bxl-rapatriement-autre").forEach { stem ->
            val bytes = REPOSITORY_CONTENT.resolve("checklists/$stem.yaml").readBytes()
            val page = out.resolve("$stem-${sha256(bytes).take(16)}.html").readText()
            checklistOf(bytes.decodeToString()).steps.forEach { step -> assertTrue("· ${step.id}" in page, "$stem: ${step.id}") }
            assertTrue(sha256(bytes) in page, stem)
        }
    }

    @Test
    fun `M1-05 escapeHtml escapes the five characters that HTML reads as markup`() {
        assertEquals("&lt;a href=&quot;x&quot;&gt;l&#39;&amp;&lt;/a&gt;", escapeHtml("<a href=\"x\">l'&</a>"))
        assertEquals("Fictif é — €", escapeHtml("Fictif é — €"))
    }

    private fun checklistOf(yaml: String): Checklist =
        toModel(ContentKind.CHECKLIST, (readYaml(yaml.toByteArray()) as YamlResult.Read).tree) as Checklist

    private fun stem(path: String): String = path.substringAfterLast('/').removeSuffix(".yaml")

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

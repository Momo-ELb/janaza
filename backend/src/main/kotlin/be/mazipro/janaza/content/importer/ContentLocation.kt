package be.mazipro.janaza.content.importer

import be.mazipro.janaza.content.ContentFile
import be.mazipro.janaza.content.ContentTree
import org.springframework.core.io.Resource
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.core.io.support.ResourcePatternResolver
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

// The content files under a Spring resource location (M2-12 spec, section 1): `classpath:content/`, the files that
// processResources embeds in the jar, by default; a `file:` folder in the tests. The same files as validateContent reads
// from a folder (ContentTree.read): every file of the content folders, and the schemas.

/** Reads the content and the schemas under [location]; an empty tree when the location does not exist. */
fun readContent(
    location: String,
    resolver: ResourcePatternResolver = PathMatchingResourcePatternResolver(),
): ContentTree {
    val root = location.removeSuffix("/") + "/"
    val rootResource = resolver.getResource(root)
    if (!rootResource.exists()) return ContentTree(emptyList(), emptyList())
    val rootUrl = rootResource.url.toString()
    val files = ContentTree.CONTENT_FOLDERS.flatMap { folder -> filesAt(resolver, "$root$folder/**", rootUrl) }
    return ContentTree(files.sortedBy { it.path }, filesAt(resolver, "${root}schema/*.schema.json", rootUrl).sortedBy { it.path })
}

/** The files that [pattern] matches, with their path relative to [rootUrl]; directories are left out. */
private fun filesAt(
    resolver: ResourcePatternResolver,
    pattern: String,
    rootUrl: String,
): List<ContentFile> =
    resolver
        .getResources(pattern)
        .filterNot { it.url.toString().endsWith("/") }
        .map { ContentFile(relativePath(it, rootUrl), it.inputStream.use { stream -> stream.readBytes() }) }

private fun relativePath(
    resource: Resource,
    rootUrl: String,
): String {
    val url = resource.url.toString()
    check(url.startsWith(rootUrl)) { "a content file outside the content location" }
    // URLs escape what a path does not ("%20"); a '+' stays a '+'.
    return URLDecoder.decode(url.removePrefix(rootUrl).replace("+", "%2B"), StandardCharsets.UTF_8)
}

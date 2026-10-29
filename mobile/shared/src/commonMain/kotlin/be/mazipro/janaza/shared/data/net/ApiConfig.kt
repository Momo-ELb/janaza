package be.mazipro.janaza.shared.data.net

/** Where the API lives. Routes are under /api/v1 (CLAUDE.md, API conventions). */
data class ApiConfig(
    /** Base URL ending with "/api/v1/". */
    val baseUrl: String,
) {
    init {
        require(baseUrl.startsWith("https://")) { "The API is reached over HTTPS only" }
        require(baseUrl.endsWith("/api/v1/")) { "The base URL ends with /api/v1/" }
    }
}

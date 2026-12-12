package com.clotube.desktop.model

enum class SearchMediaType {
    MOVIE,
    TV_SERIES,
    EPISODE
}

data class GlobalSearchResult(
    val id: String,
    val title: String,
    val originalTitle: String = "",
    val mediaType: SearchMediaType,
    val isInDrive: Boolean,
    val year: String = "",
    val overview: String = "",
    val rating: Double = 0.0,
    val posterUrl: String = "",
    val fallbackPosterUrl: String? = null,
    val candidatePosterUrls: List<String> = emptyList(),
    val backdropUrl: String = "",
    val genre: String = "",
    val castSubtitle: String = "",
    val imdbId: String = "",
    val driveMediaItem: DesktopMediaItem? = null,
    val parentSeriesItem: DesktopMediaItem? = null,
    val episodeId: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val externalSource: String = "",
    val externalId: String = "",
    val popularity: Double = 0.0,
    val voteCount: Int = 0,
    val imdbRank: Int = Int.MAX_VALUE,
    val titleMatchScore: Int = 0,
    val popularityScore: Int = 0,
    val relevanceScore: Int = 0,
    val matchedProviderIds: Set<String> = emptySet()
) {
    val isSeries: Boolean
        get() = mediaType == SearchMediaType.TV_SERIES || mediaType == SearchMediaType.EPISODE

    val fallbackPosterUrls: List<String>
        get() = candidatePosterUrls.filter { it.isNotBlank() && it != posterUrl }
}

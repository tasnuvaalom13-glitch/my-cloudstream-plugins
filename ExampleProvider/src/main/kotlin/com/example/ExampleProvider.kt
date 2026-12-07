package com.example

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import org.jsoup.nodes.Element

class ExampleProvider : MainAPI() {
    override var mainUrl = "https://filmsoo.vip"
    override var name = "FilmSoo"
    override val hasMainPage = true
    override var lang = "bn"
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    private fun Element.toSearchResult(): SearchResponse? {
        val title = selectFirst("div.data h3 a, h3 a")?.text() ?: return null
        val href = fixUrl(selectFirst("a")?.attr("href") ?: return null)
        val posterUrl = fixUrlNull(selectFirst("div.poster img, img")?.attr("src"))
        val isSeries = href.contains("/tvshows/") || href.contains("/series/")
        return if (isSeries) {
            newTvSeriesSearchResponse(title, href, TvType.TvSeries) {
                this.posterUrl = posterUrl
            }
        } else {
            newMovieSearchResponse(title, href, TvType.Movie) {
                this.posterUrl = posterUrl
            }
        }
    }

    override val mainPage = mainPageOf(
        "$mainUrl/movies/page/" to "Movies",
        "$mainUrl/tvshows/page/" to "TV Series",
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val document = app.get(request.data + page).document
        val home = document.select("div.items article.item, article.item").mapNotNull {
            it.toSearchResult()
        }
        return newHomePageResponse(request.name, home)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val document = app.get("$mainUrl/?s=$query").document
        return document.select("div.result-item article, article.item").mapNotNull {
            val title = it.selectFirst("div.title a, h3 a")?.text() ?: return@mapNotNull null
            val href = fixUrl(it.selectFirst("a")?.attr("href") ?: return@mapNotNull null)
            val poster = fixUrlNull(it.selectFirst("img")?.attr("src"))
            newMovieSearchResponse(title, href, TvType.Movie) {
                this.posterUrl = poster
            }
        }
    }

    override suspend fun load(url: String): LoadResponse? {
        val document = app.get(url).document
        val title = document.selectFirst("div.data h1, h1")?.text()?.trim() ?: return null
        val poster = fixUrlNull(document.selectFirst("div.poster img")?.attr("src"))
        val description = document.selectFirst("div.wp-content p")?.text()?.trim()

        val episodes = document.select("ul.episodios li").mapNotNull { ep ->
            val epHref = fixUrl(ep.selectFirst("a")?.attr("href") ?: return@mapNotNull null)
            val epName = ep.selectFirst("div.episodiotitle a")?.text()?.trim()
            newEpisode(epHref) {
                this.name = epName
            }
        }

        return if (episodes.isNotEmpty()) {
            newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) {
                this.posterUrl = poster
                this.plot = description
            }
        } else {
            newMovieLoadResponse(title, url, TvType.Movie, url) {
                this.posterUrl = poster
                this.plot = description
            }
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val document = app.get(data).document

        // ১. সরাসরি Video.js (<video> বা <source>) থেকে ভিডিও লিংক বের করা
        document.select("video source, video").forEach { video ->
            val src = fixUrl(video.attr("src"))
            if (src.isNotBlank()) {
                val linkType = if (src.contains(".m3u8")) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO
                callback(
                    newExtractorLink(name, name, src, linkType) {
                        this.referer = data
                    }
                )
            }
        }

        // ২. কোনো iframe-এর ভেতর প্লেয়ার থাকলে লোড করা
        document.select("div.pframe iframe, iframe.metaframe, iframe").forEach { frame ->
            val src = fixUrl(frame.attr("src"))
            if (src.isNotBlank()) {
                loadExtractor(src, data, subtitleCallback, callback)
            }
        }

        // ৩. DooPlay প্লেয়ার অপশন (admin-ajax) থাকলে লোড করা
        document.select("ul#playeroptionsul li.dooplay_player_option").forEach { opt ->
            val post = opt.attr("data-post")
            val nume = opt.attr("data-nume")
            val type = opt.attr("data-type")
            if (post.isNotBlank() && nume != "trailer") {
                val res = app.post(
                    "$mainUrl/wp-admin/admin-ajax.php",
                    data = mapOf(
                        "action" to "doo_player_ajax",
                        "post" to post,
                        "nume" to nume,
                        "type" to type
                    )
                ).parsedSafe<DooPlayResponse>()
                val embedUrl = res?.embedUrl
                if (!embedUrl.isNullOrBlank()) {
                    loadExtractor(fixUrl(embedUrl), data, subtitleCallback, callback)
                }
            }
        }
        return true
    }

    data class DooPlayResponse(
        @com.fasterxml.jackson.annotation.JsonProperty("embed_url")
        val embedUrl: String? = null
    )
}

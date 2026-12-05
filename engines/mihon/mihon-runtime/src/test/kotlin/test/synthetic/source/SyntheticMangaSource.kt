package test.synthetic.source

import android.content.SharedPreferences
import androidx.preference.EditTextPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.ParsedHttpSource
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Request
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.text.SimpleDateFormat
import java.util.Locale

class SyntheticMangaSource : ParsedHttpSource(), ConfigurableSource {
    private val preferences: SharedPreferences by lazy { getSourcePreferences() }
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    override val name: String = "Synthetic Source"
    override val baseUrl: String
        get() = preferences.getString("base_url_override", "http://127.0.0.1") ?: "http://127.0.0.1"
    override val lang: String = "en"
    override val supportsLatest: Boolean = true

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        val pref = EditTextPreference(screen.context).apply {
            key = "base_url_override"
            title = "Base URL"
            setDefaultValue("http://127.0.0.1")
        }
        screen.addPreference(pref)
    }

    private class AuthorFilter : Filter.Text("Author")

    override fun getFilterList(): FilterList = FilterList(AuthorFilter())

    override fun popularMangaRequest(page: Int): Request = GET("$baseUrl/popular/$page", headers)

    override fun popularMangaSelector(): String = "div.card"

    override fun popularMangaFromElement(element: Element): SManga =
        SManga.create().apply {
            val link = element.selectFirst("a")!!
            url = link.attr("href")
            title = link.attr("title")
            thumbnail_url = element.selectFirst("img")?.attr("src")
            memo = buildJsonObject { put("seriesSlug", "sample-slug") }
        }

    override fun popularMangaNextPageSelector(): String = "a.next"

    override fun latestUpdatesRequest(page: Int): Request = GET("$baseUrl/latest/$page", headers)

    override fun latestUpdatesSelector(): String = "div.card"

    override fun latestUpdatesFromElement(element: Element): SManga = popularMangaFromElement(element)

    override fun latestUpdatesNextPageSelector(): String? = null

    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request {
        val author = filters.filterIsInstance<AuthorFilter>().firstOrNull()?.state ?: ""
        return GET("$baseUrl/search?q=$query&author=$author&page=$page", headers)
    }

    override fun searchMangaSelector(): String = "div.card"

    override fun searchMangaFromElement(element: Element): SManga = popularMangaFromElement(element)

    override fun searchMangaNextPageSelector(): String? = "a.next"

    override fun mangaDetailsParse(document: Document): SManga =
        SManga.create().apply {
            title = document.selectFirst("h1.title")?.text() ?: ""
            author = document.selectFirst("div.author")?.text()
            description = document.selectFirst("div.desc")?.text()
        }

    override fun chapterListSelector(): String = "ul.chapters li a"

    override fun chapterFromElement(element: Element): SChapter =
        SChapter.create().apply {
            url = element.attr("href")
            name = element.text()
            val rawDate = element.attr("data-date")
            date_upload = runCatching { dateFormat.parse(rawDate)?.time ?: 0L }.getOrDefault(0L)
            memo = buildJsonObject { put("mangaSlug", "sample-slug") }
        }

    override fun pageListRequest(chapter: SChapter): Request {
        check(chapter.memo["mangaSlug"]?.jsonPrimitive?.content == "sample-slug") {
            "Missing SChapter.memo mangaSlug"
        }
        return super.pageListRequest(chapter)
    }

    override fun pageListParse(document: Document): List<Page> =
        document.select("div.pages img").mapIndexed { index, element ->
            Page(index = index, imageUrl = element.attr("data-src"))
        }

    override fun imageUrlParse(document: Document): String = ""
}

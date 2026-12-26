package com.luo.apps

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class BrowserWebsite(val name: String, val category: String, val url: String, val mark: String)

private val browserWebsites = listOf(
    BrowserWebsite("YouTube", "Video", "https://www.youtube.com", "▶"),
    BrowserWebsite("Netflix", "Video", "https://www.netflix.com", "N"),
    BrowserWebsite("Twitch", "Video", "https://www.twitch.tv", "T"),
    BrowserWebsite("Disney+", "Video", "https://www.disneyplus.com", "D"),
    BrowserWebsite("Prime Video", "Video", "https://www.primevideo.com", "P"),
    BrowserWebsite("TikTok", "Social", "https://www.tiktok.com", "♪"),
    BrowserWebsite("Vimeo", "Video", "https://vimeo.com", "V"),
    BrowserWebsite("Dailymotion", "Video", "https://www.dailymotion.com", "D"),
    BrowserWebsite("Spotify", "Music", "https://open.spotify.com", "S"),
    BrowserWebsite("SoundCloud", "Music", "https://soundcloud.com", "S"),
    BrowserWebsite("Apple Music", "Music", "https://music.apple.com", "A"),
    BrowserWebsite("Deezer", "Music", "https://www.deezer.com", "D"),
    BrowserWebsite("Bandcamp", "Music", "https://bandcamp.com", "B"),
    BrowserWebsite("Last.fm", "Music", "https://www.last.fm", "L"),
    BrowserWebsite("ChatGPT", "AI", "https://chatgpt.com", "AI"),
    BrowserWebsite("Claude", "AI", "https://claude.ai", "C"),
    BrowserWebsite("Gemini", "AI", "https://gemini.google.com", "G"),
    BrowserWebsite("Perplexity", "AI", "https://www.perplexity.ai", "P"),
    BrowserWebsite("Microsoft Copilot", "AI", "https://copilot.microsoft.com", "M"),
    BrowserWebsite("Mistral Le Chat", "AI", "https://chat.mistral.ai", "M"),
    BrowserWebsite("Poe", "AI", "https://poe.com", "P"),
    BrowserWebsite("Hugging Face", "AI", "https://huggingface.co", "H"),
    BrowserWebsite("Facebook", "Social", "https://www.facebook.com", "f"),
    BrowserWebsite("Instagram", "Social", "https://www.instagram.com", "◎"),
    BrowserWebsite("X", "Social", "https://x.com", "X"),
    BrowserWebsite("Reddit", "Social", "https://www.reddit.com", "R"),
    BrowserWebsite("Pinterest", "Social", "https://www.pinterest.com", "P"),
    BrowserWebsite("LinkedIn", "Social", "https://www.linkedin.com", "in"),
    BrowserWebsite("Snapchat", "Social", "https://www.snapchat.com", "S"),
    BrowserWebsite("Threads", "Social", "https://www.threads.net", "@"),
    BrowserWebsite("Discord", "Social", "https://discord.com", "D"),
    BrowserWebsite("Telegram Web", "Social", "https://web.telegram.org", "T"),
    BrowserWebsite("WhatsApp Web", "Social", "https://web.whatsapp.com", "W"),
    BrowserWebsite("Tumblr", "Social", "https://www.tumblr.com", "t"),
    BrowserWebsite("Wikipedia", "Knowledge", "https://www.wikipedia.org", "W"),
    BrowserWebsite("Britannica", "Knowledge", "https://www.britannica.com", "B"),
    BrowserWebsite("Wikimedia Commons", "Knowledge", "https://commons.wikimedia.org", "W"),
    BrowserWebsite("Internet Archive", "Knowledge", "https://archive.org", "A"),
    BrowserWebsite("Stack Overflow", "Knowledge", "https://stackoverflow.com", "S"),
    BrowserWebsite("Quora", "Knowledge", "https://www.quora.com", "Q"),
    BrowserWebsite("MDN", "Knowledge", "https://developer.mozilla.org", "M"),
    BrowserWebsite("Bing", "External Search", "https://www.bing.com", "B"),
    BrowserWebsite("DuckDuckGo", "External Search", "https://duckduckgo.com", "D"),
    BrowserWebsite("Brave Search", "External Search", "https://search.brave.com", "B"),
    BrowserWebsite("Yahoo", "External Search", "https://search.yahoo.com", "Y"),
    BrowserWebsite("GitHub", "Work", "https://github.com", "GH"),
    BrowserWebsite("GitLab", "Work", "https://gitlab.com", "GL"),
    BrowserWebsite("Notion", "Work", "https://www.notion.so", "N"),
    BrowserWebsite("Figma", "Work", "https://www.figma.com", "F"),
    BrowserWebsite("Canva", "Work", "https://www.canva.com", "C"),
    BrowserWebsite("Trello", "Work", "https://trello.com", "T"),
    BrowserWebsite("Slack", "Work", "https://slack.com", "S"),
    BrowserWebsite("Zoom", "Work", "https://zoom.us", "Z"),
    BrowserWebsite("Microsoft 365", "Work", "https://www.microsoft365.com", "M"),
    BrowserWebsite("Google Docs", "Work", "https://docs.google.com", "D"),
    BrowserWebsite("Dropbox", "Work", "https://www.dropbox.com", "D"),
    BrowserWebsite("Google Drive", "Work", "https://drive.google.com", "D"),
    BrowserWebsite("Airtable", "Work", "https://airtable.com", "A"),
    BrowserWebsite("Linear", "Work", "https://linear.app", "L"),
    BrowserWebsite("CodePen", "Work", "https://codepen.io", "C"),
    BrowserWebsite("Amazon", "Shopping", "https://www.amazon.com", "A"),
    BrowserWebsite("eBay", "Shopping", "https://www.ebay.com", "e"),
    BrowserWebsite("AliExpress", "Shopping", "https://www.aliexpress.com", "A"),
    BrowserWebsite("Etsy", "Shopping", "https://www.etsy.com", "E"),
    BrowserWebsite("Walmart", "Shopping", "https://www.walmart.com", "W"),
    BrowserWebsite("Noon", "Shopping", "https://www.noon.com", "N"),
    BrowserWebsite("IKEA", "Shopping", "https://www.ikea.com", "I"),
    BrowserWebsite("Nike", "Shopping", "https://www.nike.com", "N"),
    BrowserWebsite("Adidas", "Shopping", "https://www.adidas.com", "A"),
    BrowserWebsite("Shein", "Shopping", "https://www.shein.com", "S"),
    BrowserWebsite("BBC", "News", "https://www.bbc.com", "B"),
    BrowserWebsite("CNN", "News", "https://www.cnn.com", "C"),
    BrowserWebsite("Reuters", "News", "https://www.reuters.com", "R"),
    BrowserWebsite("The Guardian", "News", "https://www.theguardian.com", "G"),
    BrowserWebsite("Al Jazeera", "News", "https://www.aljazeera.com", "A"),
    BrowserWebsite("Sky News", "News", "https://news.sky.com", "S"),
    BrowserWebsite("AP News", "News", "https://apnews.com", "AP"),
    BrowserWebsite("NPR", "News", "https://www.npr.org", "N"),
    BrowserWebsite("TechCrunch", "News", "https://techcrunch.com", "T"),
    BrowserWebsite("The Verge", "News", "https://www.theverge.com", "V"),
    BrowserWebsite("ESPN", "Sports", "https://www.espn.com", "E"),
    BrowserWebsite("FIFA", "Sports", "https://www.fifa.com", "F"),
    BrowserWebsite("NBA", "Sports", "https://www.nba.com", "N"),
    BrowserWebsite("Goal", "Sports", "https://www.goal.com", "G"),
    BrowserWebsite("OneFootball", "Sports", "https://onefootball.com", "O"),
    BrowserWebsite("Steam", "Games", "https://store.steampowered.com", "S"),
    BrowserWebsite("Epic Games", "Games", "https://store.epicgames.com", "E"),
    BrowserWebsite("Roblox", "Games", "https://www.roblox.com", "R"),
    BrowserWebsite("Minecraft", "Games", "https://www.minecraft.net", "M"),
    BrowserWebsite("PlayStation", "Games", "https://www.playstation.com", "P"),
    BrowserWebsite("Xbox", "Games", "https://www.xbox.com", "X"),
    BrowserWebsite("IGN", "Games", "https://www.ign.com", "I"),
    BrowserWebsite("GameSpot", "Games", "https://www.gamespot.com", "G"),
    BrowserWebsite("Google Maps", "Travel", "https://maps.google.com", "M"),
    BrowserWebsite("Booking.com", "Travel", "https://www.booking.com", "B"),
    BrowserWebsite("Airbnb", "Travel", "https://www.airbnb.com", "A"),
    BrowserWebsite("Tripadvisor", "Travel", "https://www.tripadvisor.com", "T"),
    BrowserWebsite("Skyscanner", "Travel", "https://www.skyscanner.net", "S"),
    BrowserWebsite("Uber", "Travel", "https://www.uber.com", "U"),
    BrowserWebsite("Waze", "Travel", "https://www.waze.com", "W"),
    BrowserWebsite("Khan Academy", "Learning", "https://www.khanacademy.org", "K"),
    BrowserWebsite("edX", "Learning", "https://www.edx.org", "e"),
    BrowserWebsite("Duolingo", "Learning", "https://www.duolingo.com", "D"),
    BrowserWebsite("MIT OpenCourseWare", "Learning", "https://ocw.mit.edu", "M"),
    BrowserWebsite("Google Scholar", "Learning", "https://scholar.google.com", "G"),
    BrowserWebsite("Yahoo Mail", "Email", "https://mail.yahoo.com", "Y"),
    BrowserWebsite("Gmail", "Email", "https://mail.google.com", "G"),
    BrowserWebsite("Outlook", "Email", "https://outlook.live.com", "O"),
    BrowserWebsite("Proton Mail", "Email", "https://mail.proton.me", "P"),
    BrowserWebsite("Tutanota", "Email", "https://mail.tuta.com", "T"),
    BrowserWebsite("Google Translate", "Tools", "https://translate.google.com", "G"),
    BrowserWebsite("DeepL", "Tools", "https://www.deepl.com", "D"),
    BrowserWebsite("Speedtest", "Tools", "https://www.speedtest.net", "S"),
    BrowserWebsite("Internet Speed Test", "Tools", "https://fast.com", "F"),
    BrowserWebsite("Remove.bg", "Tools", "https://www.remove.bg", "R"),
    BrowserWebsite("TinyPNG", "Tools", "https://tinypng.com", "T"),
    BrowserWebsite("WeTransfer", "Tools", "https://wetransfer.com", "W"),
    BrowserWebsite("Pastebin", "Tools", "https://pastebin.com", "P"),
    BrowserWebsite("VirusTotal", "Tools", "https://www.virustotal.com", "V"),
    BrowserWebsite("OpenStreetMap", "Travel", "https://www.openstreetmap.org", "O"),
    BrowserWebsite("Rome2Rio", "Travel", "https://www.rome2rio.com", "R"),
    BrowserWebsite("Google Flights", "Travel", "https://www.google.com/travel/flights", "G"),
    BrowserWebsite("Agoda", "Travel", "https://www.agoda.com", "A"),
    BrowserWebsite("Expedia", "Travel", "https://www.expedia.com", "E"),
    BrowserWebsite("Kayak", "Travel", "https://www.kayak.com", "K"),
    BrowserWebsite("Hotels.com", "Travel", "https://www.hotels.com", "H"),
    BrowserWebsite("The New York Times", "News", "https://www.nytimes.com", "NY"),
    BrowserWebsite("The Washington Post", "News", "https://www.washingtonpost.com", "W"),
    BrowserWebsite("Financial Times", "News", "https://www.ft.com", "FT"),
    BrowserWebsite("Bloomberg", "News", "https://www.bloomberg.com", "B"),
    BrowserWebsite("Al Arabiya", "News", "https://www.alarabiya.net", "A"),
    BrowserWebsite("BBC Arabic", "News", "https://www.bbc.com/arabic", "B"),
    BrowserWebsite("Egypt Independent", "News", "https://www.egyptindependent.com", "E"),
    BrowserWebsite("Mada Masr", "News", "https://www.madamasr.com", "M"),
    BrowserWebsite("Youm7", "News", "https://www.youm7.com", "Y"),
    BrowserWebsite("Al Masry Al Youm", "News", "https://www.almasryalyoum.com", "A"),
    BrowserWebsite("Crunchyroll", "Video", "https://www.crunchyroll.com", "C"),
    BrowserWebsite("Hulu", "Video", "https://www.hulu.com", "H"),
    BrowserWebsite("Max", "Video", "https://www.max.com", "M"),
    BrowserWebsite("Paramount+", "Video", "https://www.paramountplus.com", "P"),
    BrowserWebsite("Peacock", "Video", "https://www.peacocktv.com", "P"),
    BrowserWebsite("Kick", "Video", "https://kick.com", "K"),
    BrowserWebsite("Rumble", "Video", "https://rumble.com", "R"),
    BrowserWebsite("Plex", "Video", "https://www.plex.tv", "P"),
    BrowserWebsite("Mixcloud", "Music", "https://www.mixcloud.com", "M"),
    BrowserWebsite("Tidal", "Music", "https://tidal.com", "T"),
    BrowserWebsite("Qobuz", "Music", "https://www.qobuz.com", "Q"),
    BrowserWebsite("Audiomack", "Music", "https://audiomack.com", "A"),
    BrowserWebsite("Genius", "Music", "https://genius.com", "G"),
    BrowserWebsite("Bluesky", "Social", "https://bsky.app", "B"),
    BrowserWebsite("Mastodon", "Social", "https://mastodon.social", "M"),
    BrowserWebsite("Minds", "Social", "https://www.minds.com", "M"),
    BrowserWebsite("VK", "Social", "https://vk.com", "VK"),
    BrowserWebsite("Weibo", "Social", "https://weibo.com", "W"),
    BrowserWebsite("LINE", "Social", "https://line.me", "L"),
    BrowserWebsite("Messenger", "Social", "https://www.messenger.com", "M"),
    BrowserWebsite("Viber", "Social", "https://www.viber.com", "V"),
    BrowserWebsite("Signal", "Social", "https://signal.org", "S"),
    BrowserWebsite("WeChat", "Social", "https://www.wechat.com", "W"),
    BrowserWebsite("Dribbble", "Work", "https://dribbble.com", "D"),
    BrowserWebsite("Behance", "Work", "https://www.behance.net", "B"),
    BrowserWebsite("Adobe Express", "Work", "https://www.adobe.com/express", "A"),
    BrowserWebsite("Framer", "Work", "https://www.framer.com", "F"),
    BrowserWebsite("Webflow", "Work", "https://webflow.com", "W"),
    BrowserWebsite("Miro", "Work", "https://miro.com", "M"),
    BrowserWebsite("Asana", "Work", "https://asana.com", "A"),
    BrowserWebsite("Monday.com", "Work", "https://monday.com", "M"),
    BrowserWebsite("ClickUp", "Work", "https://clickup.com", "C"),
    BrowserWebsite("Jira", "Work", "https://www.atlassian.com/software/jira", "J"),
    BrowserWebsite("Confluence", "Work", "https://www.atlassian.com/software/confluence", "C"),
    BrowserWebsite("Evernote", "Work", "https://evernote.com", "E"),
    BrowserWebsite("Obsidian", "Work", "https://obsidian.md", "O"),
    BrowserWebsite("Google Sheets", "Work", "https://sheets.google.com", "G"),
    BrowserWebsite("Google Slides", "Work", "https://slides.google.com", "G"),
    BrowserWebsite("Microsoft Teams", "Work", "https://teams.microsoft.com", "M"),
    BrowserWebsite("Google Meet", "Work", "https://meet.google.com", "G"),
    BrowserWebsite("Loom", "Work", "https://www.loom.com", "L"),
    BrowserWebsite("Replit", "Work", "https://replit.com", "R"),
    BrowserWebsite("StackBlitz", "Work", "https://stackblitz.com", "S"),
    BrowserWebsite("Glitch", "Work", "https://glitch.com", "G"),
    BrowserWebsite("npm", "Work", "https://www.npmjs.com", "N"),
    BrowserWebsite("Docker Hub", "Work", "https://hub.docker.com", "D"),
    BrowserWebsite("Temu", "Shopping", "https://www.temu.com", "T"),
    BrowserWebsite("Best Buy", "Shopping", "https://www.bestbuy.com", "B"),
    BrowserWebsite("Target", "Shopping", "https://www.target.com", "T"),
    BrowserWebsite("Newegg", "Shopping", "https://www.newegg.com", "N"),
    BrowserWebsite("B&H Photo", "Shopping", "https://www.bhphotovideo.com", "B"),
    BrowserWebsite("Mercado Libre", "Shopping", "https://www.mercadolibre.com", "M"),
    BrowserWebsite("Rakuten", "Shopping", "https://www.rakuten.com", "R"),
    BrowserWebsite("Carrefour", "Shopping", "https://www.carrefour.com", "C"),
    BrowserWebsite("Decathlon", "Shopping", "https://www.decathlon.com", "D"),
    BrowserWebsite("Zara", "Shopping", "https://www.zara.com", "Z"),
    BrowserWebsite("H&M", "Shopping", "https://www.hm.com", "H"),
    BrowserWebsite("Booking Egypt", "Travel", "https://www.booking.com/country/eg.html", "B"),
    BrowserWebsite("Coursera", "Learning", "https://www.coursera.org", "C"),
    BrowserWebsite("Udemy", "Learning", "https://www.udemy.com", "U"),
    BrowserWebsite("Skillshare", "Learning", "https://www.skillshare.com", "S"),
    BrowserWebsite("FutureLearn", "Learning", "https://www.futurelearn.com", "F"),
    BrowserWebsite("Brilliant", "Learning", "https://brilliant.org", "B"),
    BrowserWebsite("Wolfram Alpha", "Learning", "https://www.wolframalpha.com", "W"),
    BrowserWebsite("arXiv", "Learning", "https://arxiv.org", "A"),
    BrowserWebsite("Google Arts & Culture", "Learning", "https://artsandculture.google.com", "G"),
    BrowserWebsite("Project Gutenberg", "Learning", "https://www.gutenberg.org", "P"),
    BrowserWebsite("Open Library", "Learning", "https://openlibrary.org", "O"),
    BrowserWebsite("Rotten Tomatoes", "Entertainment", "https://www.rottentomatoes.com", "R"),
    BrowserWebsite("IMDb", "Entertainment", "https://www.imdb.com", "IMDb"),
    BrowserWebsite("Letterboxd", "Entertainment", "https://letterboxd.com", "L"),
    BrowserWebsite("Goodreads", "Entertainment", "https://www.goodreads.com", "G"),
    BrowserWebsite("MyAnimeList", "Entertainment", "https://myanimelist.net", "M"),
    BrowserWebsite("TV Guide", "Entertainment", "https://www.tvguide.com", "T"),
    BrowserWebsite("The Movie Database", "Entertainment", "https://www.themoviedb.org", "TMDB"),
    BrowserWebsite("Fandom", "Games", "https://www.fandom.com", "F"),
    BrowserWebsite("GOG", "Games", "https://www.gog.com", "G"),
    BrowserWebsite("itch.io", "Games", "https://itch.io", "i"),
    BrowserWebsite("Game Jolt", "Games", "https://gamejolt.com", "G"),
    BrowserWebsite("Nintendo", "Games", "https://www.nintendo.com", "N"),
    BrowserWebsite("EA", "Games", "https://www.ea.com", "EA"),
    BrowserWebsite("Ubisoft", "Games", "https://www.ubisoft.com", "U"),
    BrowserWebsite("Rockstar Games", "Games", "https://www.rockstargames.com", "R"),
    BrowserWebsite("Weather.com", "Tools", "https://weather.com", "W"),
    BrowserWebsite("AccuWeather", "Tools", "https://www.accuweather.com", "A"),
    BrowserWebsite("Time and Date", "Tools", "https://www.timeanddate.com", "T"),
    BrowserWebsite("Archive.today", "Knowledge", "https://archive.today", "A"),
    BrowserWebsite("W3Schools", "Learning", "https://www.w3schools.com", "W"),
    BrowserWebsite("freeCodeCamp", "Learning", "https://www.freecodecamp.org", "f"),
    BrowserWebsite("GeeksforGeeks", "Learning", "https://www.geeksforgeeks.org", "G"),
    BrowserWebsite("OpenAI", "AI", "https://openai.com", "O"),
    BrowserWebsite("Anthropic", "AI", "https://www.anthropic.com", "A"),
    BrowserWebsite("The Guardian Arabic", "News", "https://www.theguardian.com/international", "G"),
    BrowserWebsite("NASA", "Knowledge", "https://www.nasa.gov", "N"),
)


private val browserWebsiteAliases = mapOf(
    "YouTube" to listOf("يوتيوب", "يوتيب"),
    "Spotify" to listOf("سبوتيفاي", "سبوتيفى"),
    "ChatGPT" to listOf("شات جي بي تي", "تشات جي بي تي"),
    "Claude" to listOf("كلود", "كلود اي اي"),
    "Instagram" to listOf("انستجرام", "انستغرام"),
    "Facebook" to listOf("فيسبوك", "فيس بوك"),
    "TikTok" to listOf("تيك توك", "تيكتوك"),
    "Wikipedia" to listOf("ويكيبيديا"),
    "GitHub" to listOf("جيت هاب", "جيتهاب"),
    "Netflix" to listOf("نتفلكس", "نيتفلكس"),
    "Reddit" to listOf("ريديت"),
    "Discord" to listOf("ديسكورد"),
    "Telegram Web" to listOf("تيليجرام", "تلجرام"),
    "WhatsApp Web" to listOf("واتساب", "واتس اب"),
    "Amazon" to listOf("امازون", "أمازون"),
    "Noon" to listOf("نون"),
    "Al Jazeera" to listOf("الجزيرة"),
    "BBC Arabic" to listOf("بي بي سي عربي", "بي بي سي"),
    "Youm7" to listOf("اليوم السابع"),
    "Al Masry Al Youm" to listOf("المصري اليوم")
)

private fun normalizeWebsiteSearch(value: String): String = buildString {
    value.lowercase().forEach { character ->
        when {
            character.code in 0x064B..0x065F || character.code == 0x0670 || character.code == 0x0640 -> Unit
            character == 'أ' || character == 'إ' || character == 'آ' || character == 'ٱ' -> append('ا')
            character == 'ى' || character == 'ئ' -> append('ي')
            character == 'ؤ' -> append('و')
            character == 'ک' -> append('ك')
            character == 'ی' -> append('ي')
            else -> append(character)
        }
    }
}.trim()


/** Searches the built-in directory without requiring a deployed web-index service. */
internal fun searchBrowserWebsiteCatalog(query: String, limit: Int = 20): List<LuoSearchResult> {
    if (query.length > 512 || limit <= 0) return emptyList()
    val normalizedQuery = normalizeWebsiteSearch(query)
    if (normalizedQuery.isBlank()) return emptyList()
    val tokens = normalizedQuery.split(Regex("\\s+")).filter { it.isNotBlank() }
    return browserWebsites.mapNotNull { site ->
        val aliases = browserWebsiteAliases[site.name].orEmpty()
        val normalizedName = normalizeWebsiteSearch(site.name)
        val normalizedUrl = normalizeWebsiteSearch(site.url)
        val normalizedAliases = aliases.map(::normalizeWebsiteSearch)
        val searchable = normalizeWebsiteSearch(
            listOf(site.name, site.category, site.url).plus(aliases).joinToString(" ")
        )
        val score = when {
            normalizedName == normalizedQuery -> 1.0
            normalizedAliases.any { it == normalizedQuery } -> 0.98
            normalizedName.startsWith(normalizedQuery) -> 0.92
            normalizedAliases.any { it.startsWith(normalizedQuery) } -> 0.88
            normalizedUrl.contains(normalizedQuery) -> 0.82
            searchable.contains(normalizedQuery) -> 0.72
            tokens.size > 1 && tokens.all { searchable.contains(it) } -> 0.60
            else -> 0.0
        }
        if (score <= 0.0) null else LuoSearchResult(
            id = "catalog-${site.url}",
            url = site.url,
            title = site.name,
            snippet = "Official ${site.category.lowercase()} website · Luo's curated directory",
            score = score
        )
    }.sortedWith(compareByDescending<LuoSearchResult> { it.score }.thenBy { it.title.lowercase() })
        .take(limit.coerceAtMost(50))
}

internal fun browserWebsiteCatalogSize(): Int = browserWebsites.size

@Composable
internal fun BrowserWebsiteDirectory(onOpenSite: (String) -> Unit) {
    val context = LocalContext.current
    val favoritesPreferences = remember(context) {
        context.getSharedPreferences("luo_browser_sites", android.content.Context.MODE_PRIVATE)
    }
    var favorites by remember {
        mutableStateOf(favoritesPreferences.getStringSet("favorites", emptySet()).orEmpty().toSet())
    }
    var query by remember { mutableStateOf("") }
    var showAllSites by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf("All") }
    val categories = remember { listOf("All", "Favorites") + browserWebsites.map { it.category }.distinct() }
    val popular = remember {
        listOf("YouTube", "Spotify", "ChatGPT", "Claude", "Instagram", "Facebook",
            "TikTok", "Wikipedia", "GitHub", "Netflix", "Reddit", "Discord")
    }
    val normalizedQuery = normalizeWebsiteSearch(query)
    val visible = remember(normalizedQuery, selectedCategory, favorites, showAllSites) {
        val source = if (showAllSites) browserWebsites else popular.mapNotNull { name -> browserWebsites.firstOrNull { it.name == name } }
        source.filter { site ->
            val categoryMatch = when {
                !showAllSites -> true
                selectedCategory == "Favorites" -> site.url in favorites
                selectedCategory == "All" -> true
                else -> site.category == selectedCategory
            }
            val searchable = normalizeWebsiteSearch(
                listOf(site.name, site.category, site.url)
                    .plus(browserWebsiteAliases[site.name].orEmpty()).joinToString(" ")
            )
            categoryMatch && (normalizedQuery.isBlank() || searchable.contains(normalizedQuery))
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (showAllSites) "EXPLORE THE WEB" else "QUICK ACCESS",
                color = LuoPalette.muted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.8.sp
            )
            Spacer(Modifier.weight(1f))
            Text(
                if (showAllSites) "DONE" else "SEE ALL",
                color = LuoPalette.silverHighlight,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
                modifier = Modifier.clickable {
                    showAllSites = !showAllSites
                    if (showAllSites) selectedCategory = "All"
                    query = ""
                }.padding(6.dp)
            )
        }
        if (showAllSites) {
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = LuoPalette.text, fontSize = 13.sp),
                modifier = Modifier.fillMaxWidth()
                    .background(LuoPalette.surface, RoundedCornerShape(22.dp))
                    .border(1.dp, LuoPalette.silverBorder.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
                    .padding(horizontal = 15.dp, vertical = 12.dp),
                decorationBox = { inner ->
                    if (query.isEmpty()) {
                        Text("Find a website in English or Arabic", color = LuoPalette.muted, fontSize = 13.sp)
                    }
                    inner()
                }
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                categories.forEach { category ->
                    val active = category == selectedCategory
                    Text(
                        category,
                        color = if (active) Color(0xFF08090C) else LuoPalette.muted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .background(
                                if (active) LuoPalette.silverHighlight else LuoPalette.surface,
                                RoundedCornerShape(30.dp)
                            )
                            .clickable { selectedCategory = category }
                            .padding(horizontal = 11.dp, vertical = 8.dp)
                    )
                }
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            modifier = Modifier.fillMaxWidth().heightIn(max = if (showAllSites) 440.dp else 250.dp),
            userScrollEnabled = showAllSites,
            verticalArrangement = Arrangement.spacedBy(5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(visible, key = { it.url }) { site ->
                Column(
                    Modifier.fillMaxWidth().clickable { onOpenSite(site.url) }
                        .padding(horizontal = 3.dp, vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        Modifier.size(43.dp)
                            .background(LuoPalette.surfaceRaised, RoundedCornerShape(15.dp))
                            .border(1.dp, LuoPalette.silverBorder.copy(alpha = 0.4f), RoundedCornerShape(15.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            site.mark,
                            color = LuoPalette.silverHighlight,
                            fontWeight = FontWeight.Bold,
                            fontSize = if (site.mark.length > 2) 10.sp else 14.sp
                        )
                        Text(
                            if (site.url in favorites) "★" else "☆",
                            color = LuoPalette.silverHighlight,
                            fontSize = 10.sp,
                            modifier = Modifier.align(Alignment.TopEnd).clickable {
                                val updated = favorites.toMutableSet().apply {
                                    if (!add(site.url)) remove(site.url)
                                }.toSet()
                                favorites = updated
                                favoritesPreferences.edit().putStringSet("favorites", updated).apply()
                            }.padding(end = 3.dp, top = 1.dp)
                        )
                    }
                    Text(
                        site.name,
                        color = LuoPalette.text,
                        fontSize = 9.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        if (visible.isEmpty()) {
            Text("No websites match this filter.", color = LuoPalette.muted, fontSize = 11.sp)
        }
    }
}

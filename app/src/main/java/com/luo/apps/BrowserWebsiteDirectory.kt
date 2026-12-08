package com.luo.apps

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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
    BrowserWebsite("Google Search", "Search", "https://www.google.com", "G"),
    BrowserWebsite("Bing", "Search", "https://www.bing.com", "B"),
    BrowserWebsite("DuckDuckGo", "Search", "https://duckduckgo.com", "D"),
    BrowserWebsite("Brave Search", "Search", "https://search.brave.com", "B"),
    BrowserWebsite("Yahoo", "Search", "https://search.yahoo.com", "Y"),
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
    BrowserWebsite("Coursera", "Learning", "https://www.coursera.org", "C"),
    BrowserWebsite("Khan Academy", "Learning", "https://www.khanacademy.org", "K"),
    BrowserWebsite("edX", "Learning", "https://www.edx.org", "e"),
    BrowserWebsite("Duolingo", "Learning", "https://www.duolingo.com", "D"),
    BrowserWebsite("MIT OpenCourseWare", "Learning", "https://ocw.mit.edu", "M"),
    BrowserWebsite("Google Scholar", "Learning", "https://scholar.google.com", "G")
)

@Composable
internal fun BrowserWebsiteDirectory(onOpenSite: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("Popular") }
    val categories = listOf("Popular", "All") + browserWebsites.map { it.category }.distinct()
    val popular = setOf("YouTube", "Spotify", "ChatGPT", "Claude", "Instagram", "Facebook", "TikTok", "Wikipedia", "GitHub", "Netflix", "Reddit", "Discord")
    val visible = remember(query, selectedCategory) {
        browserWebsites.filter { site ->
            val categoryMatch = when (selectedCategory) {
                "Popular" -> site.name in popular
                "All" -> true
                else -> site.category == selectedCategory
            }
            categoryMatch && (query.isBlank() || site.name.contains(query, true) || site.category.contains(query, true) || site.url.contains(query, true))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("EXPLORE THE WEB", color = Color(0xFF9BAFC5), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
        BasicTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(color = Color(0xFFF2F6FC), fontSize = 14.sp),
            modifier = Modifier.fillMaxWidth().background(Color(0xFF111D2A), RoundedCornerShape(13.dp)).padding(horizontal = 14.dp, vertical = 13.dp),
            decorationBox = { inner ->
                if (query.isEmpty()) Text("Find a website...", color = Color(0xFF71849A), fontSize = 14.sp)
                inner()
            }
        )
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            categories.forEach { category ->
                val active = category == selectedCategory
                Text(category, color = if (active) Color(0xFF07111D) else Color(0xFFB9C8D8),
                    fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.background(if (active) Color(0xFF9DCBFF) else Color(0xFF142233), RoundedCornerShape(30.dp))
                        .clickable { selectedCategory = category }.padding(horizontal = 12.dp, vertical = 8.dp))
            }
        }
        Text("${visible.size} websites", color = Color(0xFF71849A), fontSize = 10.sp)
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 390.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            items(visible, key = { it.url }) { site ->
                Row(
                    Modifier.fillMaxWidth().background(Color(0xFF101A27), RoundedCornerShape(13.dp))
                        .border(1.dp, Color(0x222F4A64), RoundedCornerShape(13.dp))
                        .clickable { onOpenSite(site.url) }.padding(11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(34.dp).background(Color(0xFF1D3044), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                        Text(site.mark, color = Color(0xFFB9D9F8), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(site.name, color = Color(0xFFEAF1F8), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(site.category, color = Color(0xFF8297AD), fontSize = 10.sp)
                    }
                    Text("OPEN", color = Color(0xFF9DCBFF), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

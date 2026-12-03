package com.louis.watchlater

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class VideoItem(
    val id: String,
    val platform: String,
    val videoId: String,
    val url: String,
    val title: String,
    val thumbnail: String,
    val duration: String,
    val addedAt: Long,
    val groupIds: List<String> = listOf("grp_default")
)

data class VideoGroup(
    val id: String,
    val name: String,
    val badge: String = "📁"
)

data class CloudSyncState(
    val playlist: MutableList<VideoItem> = mutableListOf(),
    val groups: MutableList<VideoGroup> = mutableListOf(
        VideoGroup("grp_default", "預設清單", "📁"),
        VideoGroup("grp_music", "音樂收藏", "🎵"),
        VideoGroup("grp_tech", "科技開箱", "💻")
    ),
    val groupItems: MutableMap<String, MutableList<VideoItem>> = mutableMapOf(),
    val updatedAt: Long = 0L
)

object CloudSyncRepository {
    private const val PREF_NAME = "watch_later_prefs"
    private const val KEY_SYNC_CODE = "cloud_sync_code"
    private const val KEY_STATE_JSON = "cached_state_json"
    private const val NTFY_ENDPOINT = "https://ntfy.sh"
    private const val CL1P_ENDPOINT = "https://api.cl1p.net"

    fun getSyncCode(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_SYNC_CODE, "") ?: ""
    }

    fun setSyncCode(context: Context, code: String) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SYNC_CODE, code.trim()).apply()
    }

    fun saveLocalState(context: Context, state: CloudSyncState) {
        val obj = serializeState(state)
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_STATE_JSON, obj.toString()).apply()
    }

    fun loadLocalState(context: Context): CloudSyncState {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_STATE_JSON, null) ?: return CloudSyncState()
        return try {
            deserializeState(JSONObject(raw))
        } catch (_: Exception) {
            CloudSyncState()
        }
    }

    private fun getNtfyTopic(code: String): String {
        val clean = code.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return "cppd-sync-$clean"
    }

    private fun httpGet(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 15000
            }
            if (conn.responseCode in 200..299) {
                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            } else null
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun httpPost(urlStr: String, body: String, contentType: String): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Content-Type", contentType)
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            conn.responseCode in 200..299
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun downloadFromCloud(code: String): Result<CloudSyncState> = withContext(Dispatchers.IO) {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) return@withContext Result.failure(Exception("請先輸入同步碼"))

        // 1. 優先讀取 ntfy.sh (不破壞資料，支援純文字與 >4KB 附件)
        val ntfyText = httpGet("$NTFY_ENDPOINT/${getNtfyTopic(trimmed)}/json?poll=1&since=all")
        if (!ntfyText.isNullOrBlank()) {
            val lines = ntfyText.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
            for (i in lines.indices.reversed()) {
                try {
                    val evt = JSONObject(lines[i])
                    if (evt.optString("event") != "message") continue
                    var payload = evt.optString("message", "")
                    val att = evt.optJSONObject("attachment")
                    if (att != null && att.has("url")) {
                        val attBody = httpGet(att.optString("url"))
                        if (!attBody.isNullOrBlank()) payload = attBody
                    }
                    if (payload.trim().startsWith("{")) {
                        return@withContext Result.success(deserializeState(JSONObject(payload.trim())))
                    }
                } catch (_: Exception) {
                }
            }
        }

        // 2. 備援讀取 cl1p.net
        val cl1pText = httpGet("$CL1P_ENDPOINT/${URLEncoder.encode(trimmed, "UTF-8")}")
        if (!cl1pText.isNullOrBlank() && cl1pText.trim().startsWith("{")) {
            return@withContext try {
                Result.success(deserializeState(JSONObject(cl1pText.trim())))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        Result.failure(Exception("找不到同步碼「$trimmed」的雲端資料"))
    }

    suspend fun uploadToCloud(code: String, state: CloudSyncState): Result<Unit> = withContext(Dispatchers.IO) {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) return@withContext Result.failure(Exception("請先輸入同步碼"))
        val jsonStr = serializeState(state.copy(updatedAt = System.currentTimeMillis())).toString()
        val ok1 = httpPost("$NTFY_ENDPOINT/${getNtfyTopic(trimmed)}", jsonStr, "application/json; charset=utf-8")
        val ok2 = httpPost("$CL1P_ENDPOINT/${URLEncoder.encode(trimmed, "UTF-8")}", jsonStr, "text/plain; charset=utf-8")
        if (ok1 || ok2) Result.success(Unit)
        else Result.failure(Exception("雲端上傳失敗，請檢查網路連線"))
    }

    private fun packList(list: List<VideoItem>): JSONArray {
        val pMap = mapOf("youtube" to "y", "bilibili" to "b", "tiktok" to "t", "facebook" to "f")
        val arr = JSONArray()
        for (item in list) {
            val obj = JSONObject()
            obj.put("p", pMap[item.platform] ?: "y")
            obj.put("v", item.videoId)
            obj.put("t", item.title.take(100))
            obj.put("d", item.duration)
            obj.put("a", item.addedAt)
            obj.put("u", item.url)
            obj.put("i", if (item.thumbnail.startsWith("data:")) "" else item.thumbnail)
            obj.put("g", JSONArray(item.groupIds))
            arr.put(obj)
        }
        return arr
    }

    private fun unpackList(arr: JSONArray?): MutableList<VideoItem> {
        val result = mutableListOf<VideoItem>()
        if (arr == null) return result
        val pRev = mapOf("y" to "youtube", "b" to "bilibili", "t" to "tiktok", "f" to "facebook")
        for (i in 0 until arr.length()) {
            val raw = arr.optJSONObject(i) ?: continue
            if (raw.has("platform") && raw.has("url")) {
                val gArr = raw.optJSONArray("groupIds")
                val gList = mutableListOf<String>()
                if (gArr != null) {
                    for (j in 0 until gArr.length()) gList.add(gArr.optString(j))
                }
                if (gList.isEmpty()) gList.add("grp_default")
                result.add(
                    VideoItem(
                        id = raw.optString("id", "v_$i"),
                        platform = raw.optString("platform", "youtube"),
                        videoId = raw.optString("videoId", ""),
                        url = raw.optString("url", ""),
                        title = raw.optString("title", "Video"),
                        thumbnail = raw.optString("thumbnail", ""),
                        duration = raw.optString("duration", ""),
                        addedAt = raw.optLong("addedAt", System.currentTimeMillis()),
                        groupIds = gList
                    )
                )
                continue
            }
            val pCode = raw.optString("p", "y")
            val vid = raw.optString("v", "")
            val platform = pRev[pCode] ?: if (vid.length == 11) "youtube" else "bilibili"
            val addedAt = raw.optLong("a", System.currentTimeMillis())
            val url = raw.optString("u").ifEmpty {
                when (platform) {
                    "youtube" -> "https://www.youtube.com/watch?v=$vid"
                    "bilibili" -> "https://www.bilibili.com/video/$vid"
                    "facebook" -> "https://www.facebook.com/reel/$vid"
                    else -> "https://www.tiktok.com/"
                }
            }
            val thumb = raw.optString("i").ifEmpty {
                if (platform == "youtube" && vid.isNotEmpty()) "https://i.ytimg.com/vi/$vid/hqdefault.jpg" else ""
            }
            val gArr = raw.optJSONArray("g")
            val gList = mutableListOf<String>()
            if (gArr != null) {
                for (j in 0 until gArr.length()) gList.add(gArr.optString(j))
            }
            if (gList.isEmpty()) gList.add("grp_default")
            result.add(
                VideoItem(
                    id = "${platform}_${vid.ifEmpty { "v" }}_${addedAt.toString(36)}_$i",
                    platform = platform,
                    videoId = vid,
                    url = url,
                    title = raw.optString("t").ifEmpty { "Video" },
                    thumbnail = thumb,
                    duration = raw.optString("d", ""),
                    addedAt = addedAt,
                    groupIds = gList
                )
            )
        }
        return result
    }

    private fun serializeState(state: CloudSyncState): JSONObject {
        val root = JSONObject()
        root.put("playlist", packList(state.playlist))
        val gArr = JSONArray()
        for (g in state.groups) {
            val go = JSONObject()
            go.put("id", g.id)
            go.put("name", g.name)
            go.put("badge", g.badge)
            gArr.put(go)
        }
        root.put("groups", gArr)
        val giObj = JSONObject()
        for ((gid, list) in state.groupItems) {
            giObj.put(gid, packList(list))
        }
        root.put("groupItems", giObj)
        root.put("count", state.playlist.size)
        root.put("updatedAt", state.updatedAt)
        return root
    }

    private fun deserializeState(root: JSONObject): CloudSyncState {
        val playlist = unpackList(root.optJSONArray("playlist"))
        val groups = mutableListOf<VideoGroup>()
        val gArr = root.optJSONArray("groups")
        if (gArr != null && gArr.length() > 0) {
            for (i in 0 until gArr.length()) {
                val go = gArr.optJSONObject(i) ?: continue
                groups.add(
                    VideoGroup(
                        id = go.optString("id", "grp_$i"),
                        name = go.optString("name", "未命名"),
                        badge = go.optString("badge", "📁")
                    )
                )
            }
        } else {
            groups.addAll(CloudSyncState().groups)
        }
        val groupItems = mutableMapOf<String, MutableList<VideoItem>>()
        val giObj = root.optJSONObject("groupItems")
        if (giObj != null) {
            val keys = giObj.keys()
            while (keys.hasNext()) {
                val gid = keys.next()
                groupItems[gid] = unpackList(giObj.optJSONArray(gid))
            }
        }
        return CloudSyncState(
            playlist = playlist,
            groups = groups,
            groupItems = groupItems,
            updatedAt = root.optLong("updatedAt", System.currentTimeMillis())
        )
    }
}

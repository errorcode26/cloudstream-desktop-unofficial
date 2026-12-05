package com.lagradost.mihon.ipc

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.Writer

@Serializable
data class MihonWorkerRequest(
    val id: Long,
    val action: String,
    val sandboxDataDir: String? = null,
    val profileId: Int? = null,
    val extensionPath: String? = null,
    val translatedJarPath: String? = null,
    val pkgName: String? = null,
    val sourceId: Long? = null,
    val query: String? = null,
    val page: Int? = null,
    val manga: MihonMangaDto? = null,
    val chapter: MihonChapterDto? = null,
    val pageItem: MihonPageDto? = null,
    val imageUrl: String? = null,
    val imageHeaders: Map<String, String>? = null,
    val filters: List<MihonFilterDto>? = null,
    val prefKey: String? = null,
    val prefValueJson: String? = null,
    val preferencesMap: Map<String, String>? = null,
    val cookies: List<MihonCookieDto>? = null,
    val repoUrl: String? = null,
) {
    companion object {
        const val ACTION_PING = "ping"
        const val ACTION_INIT = "init"
        const val ACTION_LOAD_EXTENSION = "loadExtension"
        const val ACTION_UNLOAD_EXTENSION = "unloadExtension"
        const val ACTION_GET_LOADED_EXTENSIONS = "getLoadedExtensions"
        const val ACTION_FETCH_REPO = "fetchRepo"
        const val ACTION_POPULAR_MANGA = "popularManga"
        const val ACTION_LATEST_UPDATES = "latestUpdates"
        const val ACTION_SEARCH_MANGA = "searchManga"
        const val ACTION_GET_FILTERS = "getFilters"
        const val ACTION_MANGA_DETAILS = "mangaDetails"
        const val ACTION_CHAPTER_LIST = "chapterList"
        const val ACTION_PAGE_LIST = "pageList"
        const val ACTION_RESOLVE_IMAGE_URL = "resolveImageUrl"
        const val ACTION_FETCH_IMAGE = "fetchImage"
        const val ACTION_GET_PREFERENCES = "getPreferences"
        const val ACTION_SET_PREFERENCE = "setPreference"
        const val ACTION_SYNC_COOKIES = "syncCookies"
        const val ACTION_MEMORY_SNAPSHOT = "memorySnapshot"
    }
}

@Serializable
data class MihonWorkerResponse(
    val id: Long,
    val success: Boolean,
    val error: String? = null,
    val payloadJson: String? = null,
    val type: String = TYPE_RESPONSE,
) {
    companion object {
        const val TYPE_RESPONSE = "response"
    }
}

@Serializable
data class MihonWorkerCallbackRequest(
    val callbackId: Long,
    val type: String = TYPE_CALLBACK_REQUEST,
    val action: String,
    val url: String? = null,
    val host: String? = null,
    val headers: Map<String, String>? = null,
    val key: String? = null,
    val valueJson: String? = null,
) {
    companion object {
        const val TYPE_CALLBACK_REQUEST = "callback_request"
        const val ACTION_WEBVIEW_SOLVE = "webviewSolve"
        const val ACTION_SAVE_PREFERENCE = "savePreference"
        const val ACTION_REMOVE_PREFERENCE = "removePreference"
    }
}

@Serializable
data class MihonWorkerCallbackResponse(
    val callbackId: Long,
    val type: String = TYPE_CALLBACK_RESPONSE,
    val success: Boolean,
    val error: String? = null,
    val cookies: List<MihonCookieDto> = emptyList(),
    val userAgent: String? = null,
) {
    companion object {
        const val TYPE_CALLBACK_RESPONSE = "callback_response"
    }
}

object MihonProtocolSerializer {
    @OptIn(ExperimentalSerializationApi::class)
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    sealed class HostInboundMessage {
        data class Response(val value: MihonWorkerResponse) : HostInboundMessage()
        data class Callback(val value: MihonWorkerCallbackRequest) : HostInboundMessage()
    }

    sealed class WorkerInboundMessage {
        data class Request(val value: MihonWorkerRequest) : WorkerInboundMessage()
        data class CallbackReply(val value: MihonWorkerCallbackResponse) : WorkerInboundMessage()
    }

    inline fun <reified T> encode(value: T): String = json.encodeToString(value)

    inline fun <reified T> decode(raw: String): T = json.decodeFromString(raw)

    fun parseHostInbound(line: String): HostInboundMessage {
        val obj = json.decodeFromString<JsonObject>(line)
        val type = obj["type"]?.jsonPrimitive?.content
        return if (type == MihonWorkerCallbackRequest.TYPE_CALLBACK_REQUEST) {
            HostInboundMessage.Callback(json.decodeFromString<MihonWorkerCallbackRequest>(line))
        } else {
            HostInboundMessage.Response(json.decodeFromString<MihonWorkerResponse>(line))
        }
    }

    fun parseWorkerInbound(line: String): WorkerInboundMessage {
        val obj = json.decodeFromString<JsonObject>(line)
        val type = obj["type"]?.jsonPrimitive?.content
        return if (type == MihonWorkerCallbackResponse.TYPE_CALLBACK_RESPONSE) {
            WorkerInboundMessage.CallbackReply(json.decodeFromString<MihonWorkerCallbackResponse>(line))
        } else {
            WorkerInboundMessage.Request(json.decodeFromString<MihonWorkerRequest>(line))
        }
    }

    fun writeLine(writer: Writer, jsonLine: String) {
        writer.write(jsonLine)
        writer.write("\n")
        writer.flush()
    }
}

package com.dashieapp.Dashie.halite.screensaver

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * HTTP client for the Immich API.
 * Handles authentication, login, album listing, asset fetching, and thumbnail downloads.
 */
class ImmichApiClient(
    private var serverUrl: String,
    private var accessToken: String
) {
    companion object {
        private const val TAG = "ImmichApiClient"
        private const val CONNECT_TIMEOUT_MS = 10000L
        private const val READ_TIMEOUT_MS = 30000L
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()

        // search/metadata paging — see searchAlbumAssets. The cap exists so a server that keeps
        // handing back a nextPage cannot spin forever; at this size it is ~20k photos.
        private const val SEARCH_PAGE_SIZE = 1000
        private const val MAX_SEARCH_PAGES = 20
    }

    // Immich is typically self-hosted (often on the LAN with a self-signed
    // cert), so accept LAN certs. Public Immich deployments fall back to
    // strict validation automatically.
    private val httpClient = com.dashieapp.Dashie.util.LocalHostsTrustingHttpClient.builder()
        .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    fun updateCredentials(serverUrl: String, accessToken: String) {
        this.serverUrl = serverUrl.trimEnd('/')
        this.accessToken = accessToken
    }

    /**
     * Login with email/password and return the access token.
     * POST /api/auth/login
     */
    suspend fun login(email: String, password: String): LoginResult = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().apply {
                put("email", email)
                put("password", password)
            }
            val request = Request.Builder()
                .url("$serverUrl/api/auth/login")
                .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            val response = httpClient.newCall(request).execute()
            val responseBody = response.body?.string() ?: "{}"

            if (!response.isSuccessful) {
                val error = try {
                    JSONObject(responseBody).optString("message", "Login failed (${response.code})")
                } catch (_: Exception) {
                    "Login failed (${response.code})"
                }
                Log.w(TAG, "Login failed: $error")
                return@withContext LoginResult(success = false, error = error)
            }

            val json = JSONObject(responseBody)
            val token = json.optString("accessToken", "")
            if (token.isEmpty()) {
                return@withContext LoginResult(success = false, error = "No access token in response")
            }

            accessToken = token
            Log.i(TAG, "Immich login successful")
            LoginResult(success = true, accessToken = token)
        } catch (e: Exception) {
            Log.e(TAG, "Login error", e)
            LoginResult(success = false, error = "Connection failed: ${e.message}")
        }
    }

    /**
     * Validate the current access token.
     * POST /api/auth/validateToken
     */
    suspend fun validateToken(): Boolean = withContext(Dispatchers.IO) {
        try {
            val request = buildAuthRequest("$serverUrl/api/auth/validateToken")
                .post("".toRequestBody(JSON_MEDIA_TYPE))
                .build()
            val response = httpClient.newCall(request).execute()
            response.isSuccessful
        } catch (e: Exception) {
            Log.w(TAG, "Token validation failed: ${e.message}")
            false
        }
    }

    /**
     * Get all albums accessible to the authenticated user.
     * Fetches both owned and shared albums separately because the Immich API
     * only returns owned albums when the shared parameter is omitted.
     * See: home-assistant/core#159653
     */
    suspend fun getAlbums(): List<ImmichAlbum> = withContext(Dispatchers.IO) {
        try {
            val albumsById = mutableMapOf<String, ImmichAlbum>()

            // Fetch owned albums (shared=false) and shared albums (shared=true) separately
            for (shared in listOf(false, true)) {
                val request = buildAuthRequest("$serverUrl/api/albums?shared=$shared").build()
                val response = httpClient.newCall(request).execute()

                if (!response.isSuccessful) {
                    Log.w(TAG, "Failed to fetch albums (shared=$shared): ${response.code}")
                    continue
                }

                val body = response.body?.string() ?: "[]"
                val array = JSONArray(body)

                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val id = obj.getString("id")
                    if (id !in albumsById) {
                        albumsById[id] = ImmichAlbum(
                            id = id,
                            albumName = obj.getString("albumName"),
                            assetCount = obj.optInt("assetCount", 0),
                            thumbnailAssetId = obj.optString("albumThumbnailAssetId", "")
                                .ifEmpty { null }
                        )
                    }
                }
            }

            val albums = albumsById.values.toList()
            Log.i(TAG, "Fetched ${albums.size} albums from Immich (owned + shared)")
            albums
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching albums", e)
            emptyList()
        }
    }

    /**
     * Get assets for a specific album.
     * GET /api/albums/{id}
     *
     * Returns `null` when the album could not be READ, and an empty list only when the album
     * genuinely contains no images. Those two were the same value until 2026-09-08, and the
     * caller cannot behave correctly without the distinction: a failed read must not be
     * presented to the user as an empty album (see [ImmichPhotoSource.sync]).
     *
     * Every exit logs. Four exits existed before and only two of them did, which is why a
     * field report took a full session to localise: the two silent ones — a 200 carrying no
     * `assets` array, and an album whose assets all fail the IMAGE filter — are exactly the
     * ones that were firing.
     *
     * ⚠️ **Two server shapes, and this handles both.** Older Immich returns the album's assets
     * inline as `assets`. Immich 3.x does not return them from this endpoint at all, so the
     * no-array branch falls back to [searchAlbumAssets] rather than reporting failure. Neither
     * shape is version-detected; the response itself selects the path.
     */
    suspend fun getAlbumAssets(albumId: String): List<ImmichAsset>? = withContext(Dispatchers.IO) {
        try {
            val request = buildAuthRequest("$serverUrl/api/albums/$albumId").build()
            val response = httpClient.newCall(request).execute()

            if (!response.isSuccessful) {
                Log.w(TAG, "DROP: album $albumId — HTTP ${response.code}")
                return@withContext null
            }

            val body = response.body?.string() ?: "{}"
            val json = JSONObject(body)
            val assetsArray = json.optJSONArray("assets")
            if (assetsArray == null) {
                // MEASURED 2026-09-08 against Immich 3.1.0 (X-status s6 cont.1): this endpoint
                // no longer carries `assets` AT ALL, on any album, and no parameter brings it
                // back (`withoutAssets=false` does not; `/api/albums/{id}/assets` is a 404).
                // `assetCount` is still correct, which is why the album picker reads healthy
                // while every album resolves to zero photos.
                //
                // We do NOT version-gate. Old servers still answer with the array above and
                // are untouched; this branch — which until now was pure failure — becomes the
                // fallback. So the client works on both shapes without knowing the version,
                // and a server that supports neither fails exactly as it does today.
                Log.w(
                    TAG,
                    "album $albumId — HTTP 200 but no 'assets' array (assetCount=" +
                        "${json.optInt("assetCount", -1)}, top-level keys=" +
                        "${json.keys().asSequence().toList()}); falling back to search/metadata"
                )
                return@withContext searchAlbumAssets(albumId)
            }

            val parsed = parseAssets(assetsArray)
            if (parsed.isEmpty() && assetsArray.length() > 0) {
                Log.w(
                    TAG,
                    "DROP: album $albumId — ${assetsArray.length()} assets present but none " +
                        "survived the IMAGE filter (videos only?)"
                )
            } else {
                Log.i(TAG, "Album $albumId: ${assetsArray.length()} assets, ${parsed.size} images")
            }
            parsed
        } catch (e: Exception) {
            Log.e(TAG, "DROP: album $albumId — fetch threw", e)
            null
        }
    }

    /**
     * Fetch an album's assets through the search API, for servers whose album-detail response
     * carries no `assets` array (Immich 3.x — see [getAlbumAssets]).
     *
     * `POST /api/search/metadata {"albumIds":[id], "size":N, "page":P, "withExif":true}`
     *
     * **`withExif` is sent to avoid a round-trip per photo, NOT to avoid a missing overlay.**
     * Without it the items come back with no `exifInfo` object and [parseAssets] builds every
     * asset with `exifInfo = null` — but `ImmichPhotoSource` already recovers that per asset via
     * `getAssetDetails` (`GET /api/assets/{id}`, verified 2026-09-08 to carry all ten fields the
     * parser reads). So omitting the flag costs one extra HTTP request for **every photo the
     * slideshow displays**; it does not lose metadata.
     * ⚠️ An earlier version of this comment claimed the overlay disappeared silently. It does
     * not, and the correction is recorded in X-status s6 cont.3 — `search/random` has always
     * come back without `exifInfo` and the screensaver has always been paying that round-trip.
     *
     * Pagination is by `nextPage`, which is a **STRING** page number or JSON null on the last
     * page (measured: 143 assets at size 50 → `"2"`, `"3"`, null). `total` and `count` are
     * PER PAGE, not overall, so neither can serve as the completion oracle.
     *
     * Returns null on any failed read, and an empty list only for a genuinely empty album —
     * the same contract as [getAlbumAssets], which this feeds.
     */
    private fun searchAlbumAssets(albumId: String): List<ImmichAsset>? {
        val collected = mutableListOf<ImmichAsset>()
        var rawAssetCount = 0
        var page = 1

        while (page <= MAX_SEARCH_PAGES) {
            val requestBody = JSONObject().apply {
                put("albumIds", JSONArray().put(albumId))
                put("size", SEARCH_PAGE_SIZE)
                put("page", page)
                put("withExif", true)
            }
            val request = buildAuthRequest("$serverUrl/api/search/metadata")
                .post(requestBody.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                Log.w(TAG, "DROP: album $albumId — search/metadata page $page HTTP ${response.code}")
                return null
            }

            val json = JSONObject(response.body?.string() ?: "{}")
            val assets = json.optJSONObject("assets")
            if (assets == null) {
                Log.w(
                    TAG,
                    "DROP: album $albumId — search/metadata page $page returned 200 with no " +
                        "'assets' object; top-level keys=${json.keys().asSequence().toList()}"
                )
                return null
            }

            val items = assets.optJSONArray("items") ?: JSONArray()
            rawAssetCount += items.length()
            collected += parseAssets(items)

            // nextPage is a string page number, or null/absent on the last page.
            val nextPage = assets.opt("nextPage")
            if (nextPage == null || nextPage == JSONObject.NULL) break
            page++
        }

        if (page > MAX_SEARCH_PAGES) {
            // Not a silent truncation: an album this large, or a server that never stops
            // handing out a nextPage, is worth seeing in a log rather than guessing at later.
            Log.w(
                TAG,
                "DROP: album $albumId — search/metadata stopped at the $MAX_SEARCH_PAGES-page " +
                    "cap with ${collected.size} images; the result may be incomplete"
            )
        }

        if (collected.isEmpty() && rawAssetCount > 0) {
            Log.w(
                TAG,
                "DROP: album $albumId — search/metadata returned $rawAssetCount assets but none " +
                    "survived the IMAGE filter (videos only?)"
            )
        } else {
            Log.i(TAG, "Album $albumId via search: $rawAssetCount assets, ${collected.size} images")
        }
        return collected
    }

    /**
     * Get random assets (for "all photos" mode).
     * POST /api/search/random
     */
    suspend fun getRandomAssets(count: Int = 50): List<ImmichAsset> = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().apply {
                put("size", count)
                put("type", "IMAGE")
            }
            val request = buildAuthRequest("$serverUrl/api/search/random")
                .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                Log.w(TAG, "Failed to fetch random assets: ${response.code}")
                return@withContext emptyList()
            }

            val responseBody = response.body?.string() ?: "[]"
            val array = JSONArray(responseBody)
            parseAssets(array)
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching random assets", e)
            emptyList()
        }
    }

    /**
     * Get full metadata for a single asset.
     * GET /api/assets/{id}
     * Used when the list endpoint doesn't include exifInfo.
     */
    suspend fun getAssetDetails(assetId: String): ImmichAsset? = withContext(Dispatchers.IO) {
        try {
            val request = buildAuthRequest("$serverUrl/api/assets/$assetId").build()
            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                Log.w(TAG, "Failed to fetch asset details for $assetId: ${response.code}")
                return@withContext null
            }
            val body = response.body?.string() ?: "{}"
            val obj = JSONObject(body)
            val array = JSONArray().put(obj)
            parseAssets(array).firstOrNull()
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching asset details for $assetId", e)
            null
        }
    }

    /**
     * Download a preview-size thumbnail for an asset.
     * GET /api/assets/{id}/thumbnail?size=preview
     */
    suspend fun downloadThumbnail(assetId: String): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val request = buildAuthRequest(
                "$serverUrl/api/assets/$assetId/thumbnail?size=preview"
            ).build()

            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                Log.w(TAG, "Failed to download thumbnail for $assetId: ${response.code}")
                return@withContext null
            }

            response.body?.bytes()
        } catch (e: Exception) {
            Log.e(TAG, "Error downloading thumbnail for $assetId", e)
            null
        }
    }

    /**
     * Get total image count from asset statistics.
     * GET /api/assets/statistics
     */
    suspend fun getAssetStatistics(): Int = withContext(Dispatchers.IO) {
        try {
            val request = buildAuthRequest("$serverUrl/api/assets/statistics").build()
            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                Log.w(TAG, "Failed to fetch asset statistics: ${response.code}")
                return@withContext -1
            }
            val body = response.body?.string() ?: "{}"
            val json = JSONObject(body)
            val images = json.optInt("images", -1)
            Log.d(TAG, "Asset statistics: images=$images")
            images
        } catch (e: Exception) {
            Log.w(TAG, "Error fetching asset statistics: ${e.message}")
            -1
        }
    }

    private fun buildAuthRequest(url: String): Request.Builder {
        return Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
    }

    private fun parseAssets(array: JSONArray): List<ImmichAsset> {
        val assets = mutableListOf<ImmichAsset>()
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val type = obj.optString("type", "IMAGE")
            if (type != "IMAGE") continue

            val exifObj = obj.optJSONObject("exifInfo")
            val exifInfo = exifObj?.let {
                ImmichExifInfo(
                    dateTimeOriginal = it.optString("dateTimeOriginal", "").takeIf { v -> v.isNotEmpty() && v != "null" },
                    latitude = if (it.has("latitude") && !it.isNull("latitude")) it.optDouble("latitude") else null,
                    longitude = if (it.has("longitude") && !it.isNull("longitude")) it.optDouble("longitude") else null,
                    city = it.optString("city", "").takeIf { v -> v.isNotEmpty() && v != "null" },
                    state = it.optString("state", "").takeIf { v -> v.isNotEmpty() && v != "null" },
                    country = it.optString("country", "").takeIf { v -> v.isNotEmpty() && v != "null" },
                    make = it.optString("make", "").takeIf { v -> v.isNotEmpty() && v != "null" },
                    model = it.optString("model", "").takeIf { v -> v.isNotEmpty() && v != "null" },
                    exifImageWidth = if (it.has("exifImageWidth") && !it.isNull("exifImageWidth")) it.optInt("exifImageWidth") else null,
                    exifImageHeight = if (it.has("exifImageHeight") && !it.isNull("exifImageHeight")) it.optInt("exifImageHeight") else null
                )
            }

            assets.add(ImmichAsset(
                id = obj.getString("id"),
                originalFileName = obj.optString("originalFileName", "unknown.jpg"),
                type = type,
                thumbhash = obj.optString("thumbhash", "").ifEmpty { null },
                originalMimeType = obj.optString("originalMimeType", "image/jpeg"),
                exifInfo = exifInfo,
                localDateTime = obj.optString("localDateTime", "").ifEmpty { null }
            ))
        }
        Log.d(TAG, "Parsed ${assets.size} image assets")
        return assets
    }

    // ── Data Classes ────────────────────────────────────────────────

    data class LoginResult(
        val success: Boolean,
        val accessToken: String? = null,
        val error: String? = null
    )
}

data class ImmichAlbum(
    val id: String,
    val albumName: String,
    val assetCount: Int,
    val thumbnailAssetId: String?
)

data class ImmichAsset(
    val id: String,
    val originalFileName: String,
    val type: String,
    val thumbhash: String?,
    val originalMimeType: String,
    val exifInfo: ImmichExifInfo?,
    val localDateTime: String?
)

data class ImmichExifInfo(
    val dateTimeOriginal: String?,
    val latitude: Double?,
    val longitude: Double?,
    val city: String?,
    val state: String?,
    val country: String?,
    val make: String?,
    val model: String?,
    val exifImageWidth: Int? = null,
    val exifImageHeight: Int? = null
)

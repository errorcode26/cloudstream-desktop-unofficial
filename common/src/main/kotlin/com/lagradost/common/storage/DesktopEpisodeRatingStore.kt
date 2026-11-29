package com.lagradost.common.storage

import com.lagradost.common.db.DatabaseFactory
import com.lagradost.common.logging.AppLogger

data class EpisodeRatingRecord(
    val profileId: Int,
    val showKey: String,
    val season: Int,
    val episode: Int,
    val rating100: Int,
    val updatedAt: Long,
)

/**
 * Persists per-episode personal ratings (`10..100`, corresponding to `1..10`) per profile in SQLite.
 */
object DesktopEpisodeRatingStore {
    fun normalizeRating100(rawScore100: Int?): Int? {
        val raw = rawScore100 ?: return null
        if (raw <= 0) return null
        return raw.coerceIn(10, 100)
    }

    fun getRatingsForShowKeys(
        showKeys: List<String>,
        profileId: Int = DesktopDataStore.activeProfileId,
    ): Map<Pair<Int, Int>, Int> {
        val cleanKeys = showKeys.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanKeys.isEmpty() || DesktopDataStore.isWorkerMode) return emptyMap()
        return DesktopDataStore.withDbLock {
            try {
                val queries = DatabaseFactory.database.cloudstreamDBQueries
                val resolved = HashMap<Pair<Int, Int>, EpisodeRatingRecord>()
                for (key in cleanKeys) {
                    val rows = queries.selectEpisodeRatingsForShow(profileId.toLong(), key).executeAsList()
                    for (row in rows) {
                        val season = row.season.toInt().coerceAtLeast(1)
                        val episode = row.episode.toInt()
                        if (episode <= 0 || row.rating100 <= 0L) continue
                        val epKey = season to episode
                        val existing = resolved[epKey]
                        if (existing == null || row.updatedAt >= existing.updatedAt) {
                            resolved[epKey] = EpisodeRatingRecord(
                                profileId = profileId,
                                showKey = row.showKey,
                                season = season,
                                episode = episode,
                                rating100 = row.rating100.toInt(),
                                updatedAt = row.updatedAt,
                            )
                        }
                    }
                }
                resolved.mapValues { (_, record) -> record.rating100 }
            } catch (e: Exception) {
                AppLogger.e("Failed to load episode ratings for profile $profileId", e)
                emptyMap()
            }
        }
    }

    fun setEpisodeRating(
        showKey: String,
        season: Int,
        episode: Int,
        rating100: Int?,
        candidateAliasKeys: List<String> = listOf(showKey),
        profileId: Int = DesktopDataStore.activeProfileId,
    ) {
        val cleanKey = showKey.trim()
        if (cleanKey.isEmpty() || episode <= 0 || DesktopDataStore.isWorkerMode) return
        val normalizedSeason = season.coerceAtLeast(1).toLong()
        val normalizedEpisode = episode.toLong()
        val validScore = normalizeRating100(rating100)
        val keysToClean = (candidateAliasKeys + cleanKey).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        DesktopDataStore.withDbLock {
            try {
                val queries = DatabaseFactory.database.cloudstreamDBQueries
                queries.transaction {
                    if (validScore == null) {
                        for (alias in keysToClean) {
                            queries.deleteEpisodeRating(
                                profileId = profileId.toLong(),
                                showKey = alias,
                                season = normalizedSeason,
                                episode = normalizedEpisode,
                            )
                        }
                    } else {
                        for (alias in keysToClean) {
                            if (alias != cleanKey) {
                                queries.deleteEpisodeRating(
                                    profileId = profileId.toLong(),
                                    showKey = alias,
                                    season = normalizedSeason,
                                    episode = normalizedEpisode,
                                )
                            }
                        }
                        queries.upsertEpisodeRating(
                            profileId = profileId.toLong(),
                            showKey = cleanKey,
                            season = normalizedSeason,
                            episode = normalizedEpisode,
                            rating100 = validScore.toLong(),
                            updatedAt = System.currentTimeMillis(),
                        )
                    }
                }
            } catch (e: Exception) {
                AppLogger.e("Failed to persist episode rating for $cleanKey S${normalizedSeason}E$normalizedEpisode", e)
            }
        }
        DesktopDataStore.notifyEpisodeRatingsChanged()
    }

    fun clearAllRatings(profileId: Int = DesktopDataStore.activeProfileId) {
        if (DesktopDataStore.isWorkerMode) return
        DesktopDataStore.withDbLock {
            try {
                DatabaseFactory.database.cloudstreamDBQueries.deleteEpisodeRatingsForProfile(profileId.toLong())
            } catch (e: Exception) {
                AppLogger.e("Failed to clear episode ratings for profile $profileId", e)
            }
        }
        DesktopDataStore.notifyEpisodeRatingsChanged()
    }
}

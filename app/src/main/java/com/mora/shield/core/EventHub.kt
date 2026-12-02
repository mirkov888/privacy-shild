package com.mora.shield.core

import kotlinx.coroutines.flow.Flow

internal class EventHub(private val dao: CoreDao) {
    /** Bangun entitas yang aman disimpan, atau null bila event tidak valid. */
    private fun toEntity(event: MoraEvent): ActivityEventEntity? {
        if (!CoreSanitizer.validPackage(event.sourcePackage)) return null
        if (!CoreSanitizer.validEventType(event.eventType)) return null
        if (event.eventId.isBlank() || event.eventId.length > 160) return null
        return ActivityEventEntity(
            eventId = event.eventId,
            sourcePackage = event.sourcePackage,
            eventType = event.eventType,
            title = CoreSanitizer.cleanText(event.title, 120),
            affectedPackage = if (CoreSanitizer.validPackage(event.affectedPackage)) event.affectedPackage else "",
            detail = CoreSanitizer.cleanText(event.detail, 700),
            severity = event.severity.wireValue,
            occurredAtMs = event.occurredAtMs.coerceAtLeast(0L),
            receivedAtMs = System.currentTimeMillis()
        )
    }

    suspend fun publish(event: MoraEvent): Boolean {
        val safe = toEntity(event) ?: return false
        val inserted = dao.insertEvent(safe) != -1L
        dao.trimEvents(5000)
        return inserted
    }

    /** Terbitkan banyak event dalam satu insert batch; mengembalikan event yang benar-benar tersimpan. */
    suspend fun publishAll(events: List<MoraEvent>): List<MoraEvent> {
        val valid = events.mapNotNull { event -> toEntity(event)?.let { event to it } }
        if (valid.isEmpty()) return emptyList()
        val rowIds = dao.insertEvents(valid.map { it.second })
        dao.trimEvents(5000)
        return valid.filterIndexed { index, _ -> rowIds.getOrElse(index) { -1L } != -1L }.map { it.first }
    }

    suspend fun recent(limit: Int): List<ActivityEventEntity> = dao.recentEvents(limit.coerceIn(1, 5000))

    fun observe(limit: Int): Flow<List<ActivityEventEntity>> = dao.observeRecentEvents(limit.coerceIn(1, 5000))
}

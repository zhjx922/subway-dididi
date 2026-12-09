package com.dididi.subway.trip

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 当前行程，UI 和前台服务共享。 */
class TripStore {
    private val _trip = MutableStateFlow<Trip?>(null)
    val trip: StateFlow<Trip?> = _trip
    fun set(t: Trip?) { _trip.value = t }
    fun update(f: (Trip) -> Trip) { _trip.value?.let { _trip.value = f(it) } }
}

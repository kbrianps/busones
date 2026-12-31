package com.kbrianps.busones

import android.app.Application
import com.kbrianps.busones.core.data.AppPreferences
import com.kbrianps.busones.core.data.BusRepository
import com.kbrianps.busones.core.data.GtfsAssets
import com.kbrianps.busones.core.data.ItsClient

class AppGraph(app: Application) {
    val gtfs = GtfsAssets(app.assets)
    val repository = BusRepository(gtfs, ItsClient())
    val preferences = AppPreferences(app)
}

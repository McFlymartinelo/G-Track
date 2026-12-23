package com.gtrack.auto

import com.gtrack.auto.pages.AutoTelemetryPage
import com.gtrack.widgets.WidgetType

object CarWidgetDefaults {

    fun layoutForPage(page: AutoTelemetryPage): List<WidgetType> = when (page) {
        AutoTelemetryPage.DATA_1 -> data1()
        AutoTelemetryPage.DATA_2 -> data2()
        AutoTelemetryPage.LIVE_MAP -> data1()
    }

    /** Page 1 — pilotage : pas de widget rapport (peu utile), priorité aux pressions. */
    fun data1(): List<WidgetType> = listOf(
        WidgetType.SPEED,
        WidgetType.RPM,
        WidgetType.OIL_PRESSURE,
        WidgetType.THROTTLE,
        WidgetType.BRAKE_PRESSURE,
        WidgetType.DELTA_CHRONO
    )

    /** Page 2 — températures & pneus : widget compact 4 pneus. */
    fun data2(): List<WidgetType> = listOf(
        WidgetType.OIL_TEMP,
        WidgetType.GEARBOX_OIL_TEMP,
        WidgetType.WATER_TEMP,
        WidgetType.TIRE_QUICK,
        WidgetType.TIRE_TEMP_FL,
        WidgetType.FUEL_LEVEL
    )

    /** Deux pages de 6 widgets personnalisables (Data 1 / Data 2). */
    fun twoCarPages(): List<List<WidgetType>> = listOf(
        data1(),
        data2()
    )
}

package com.gtrack.ui.gtrack

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.gtrack.telemetry.TelemetryData
import com.gtrack.widgets.WidgetCategory
import com.gtrack.widgets.WidgetType
import com.gtrack.widgets.formatMs

/** Libellés « métier » utilisés dans la configuration et les tuiles. */
@Composable
fun gtWidgetLabel(type: WidgetType): String = when (type) {
    WidgetType.THROTTLE, WidgetType.PEDAL -> "Papillon / pédale"
    WidgetType.OIL_TEMP -> "Huile moteur"
    WidgetType.GEARBOX_OIL_TEMP -> "Huile boîte"
    WidgetType.WATER_TEMP -> "Liquide de refroidissement"
    WidgetType.TIRE_QUICK, WidgetType.TIRE_MONITOR -> "Pneus (4 roues)"
    WidgetType.TIRE_TEMP_FL -> "Temp. pneu max"
    WidgetType.ENGINE_LOAD -> "Charge moteur"
    WidgetType.AFR -> "Rapport air/essence"
    WidgetType.IGNITION -> "Avance allumage"
    WidgetType.O2_VOLTAGE -> "Sonde O2"
    else -> stringResource(type.titleRes)
}

/**
 * Configuration des widgets des pages Android Auto.
 *
 * Page 1 : 6 emplacements simples (grille 3×2).
 * Page 2 : 5 emplacements dont le 4ᵉ est large (2 colonnes), comme le widget 4 pneus du mockup.
 */
object GtWidgets {
    const val PAGE1_SLOTS = 6
    const val PAGE2_SLOTS = 5
    const val PAGE2_WIDE_SLOT = 3

    fun defaultPage1(): List<WidgetType> = listOf(
        WidgetType.SPEED,
        WidgetType.RPM,
        WidgetType.OIL_PRESSURE,
        WidgetType.THROTTLE,
        WidgetType.BRAKE_PRESSURE,
        WidgetType.DELTA_CHRONO
    )

    fun defaultPage2(): List<WidgetType> = listOf(
        WidgetType.OIL_TEMP,
        WidgetType.GEARBOX_OIL_TEMP,
        WidgetType.WATER_TEMP,
        WidgetType.TIRE_QUICK,
        WidgetType.TIRE_TEMP_FL
    )

    /** Sélection proposée dans l'éditeur, sans doublons de variantes de pneus/TPMS. */
    private val choices: List<WidgetType> = listOf(
        WidgetType.SPEED,
        WidgetType.RPM,
        WidgetType.GEAR,
        WidgetType.OIL_PRESSURE,
        WidgetType.TURBO_PRESSURE,
        WidgetType.INTAKE_PRESSURE,
        WidgetType.ATMO_PRESSURE,
        WidgetType.BRAKE_PRESSURE,
        WidgetType.THROTTLE,
        WidgetType.ENGINE_LOAD,
        WidgetType.AFR,
        WidgetType.IGNITION,
        WidgetType.TORQUE,
        WidgetType.LATERAL_G,
        WidgetType.STEERING,
        WidgetType.O2_VOLTAGE,
        WidgetType.OIL_TEMP,
        WidgetType.GEARBOX_OIL_TEMP,
        WidgetType.WATER_TEMP,
        WidgetType.INTAKE_TEMP,
        WidgetType.CAT_TEMP,
        WidgetType.EGT,
        WidgetType.EXT_TEMP,
        WidgetType.BATT_TEMP,
        WidgetType.TIRE_QUICK,
        WidgetType.TIRE_TEMP_FL,
        WidgetType.FUEL_LEVEL,
        WidgetType.BATT_VOLT,
        WidgetType.BATT_CURRENT,
        WidgetType.BATT_SOC,
        WidgetType.DELTA_CHRONO,
        WidgetType.LAP_TIME
    )

    fun groupedChoices(): List<Pair<WidgetCategory, List<WidgetType>>> =
        WidgetCategory.entries.mapNotNull { category ->
            val types = choices.filter { it.category == category }
            if (types.isEmpty()) null else category to types
        }

    fun normalizePage1(widgets: List<WidgetType>): List<WidgetType> {
        val valid = widgets.filter { it in choices }.take(PAGE1_SLOTS).toMutableList()
        val fill = defaultPage1().filter { it !in valid }
        var index = 0
        while (valid.size < PAGE1_SLOTS && index < fill.size) {
            valid.add(fill[index++])
        }
        while (valid.size < PAGE1_SLOTS) valid.add(WidgetType.SPEED)
        return valid
    }

    fun normalizePage2(widgets: List<WidgetType>): List<WidgetType> {
        val valid = widgets.filter { it in choices }.take(PAGE2_SLOTS).toMutableList()
        val fill = defaultPage2().filter { it !in valid }
        var index = 0
        while (valid.size < PAGE2_SLOTS && index < fill.size) {
            valid.add(fill[index++])
        }
        while (valid.size < PAGE2_SLOTS) valid.add(WidgetType.OIL_TEMP)
        return valid
    }

    fun isTireWidget(type: WidgetType): Boolean = when (type) {
        WidgetType.TIRE_QUICK,
        WidgetType.TIRE_MONITOR,
        WidgetType.TIRE_WHEEL_FL,
        WidgetType.TIRE_WHEEL_FR,
        WidgetType.TIRE_WHEEL_RL,
        WidgetType.TIRE_WHEEL_RR,
        WidgetType.TIRE_PRESS_FL,
        WidgetType.TIRE_PRESS_FR,
        WidgetType.TIRE_PRESS_RL,
        WidgetType.TIRE_PRESS_RR,
        WidgetType.TIRE_TEMP_FL,
        WidgetType.TIRE_TEMP_FR,
        WidgetType.TIRE_TEMP_RL,
        WidgetType.TIRE_TEMP_RR,
        WidgetType.TPMS_FL,
        WidgetType.TPMS_FR,
        WidgetType.TPMS_RL,
        WidgetType.TPMS_RR -> true
        else -> false
    }

    fun isTemperature(type: WidgetType): Boolean = when (type) {
        WidgetType.OIL_TEMP,
        WidgetType.GEARBOX_OIL_TEMP,
        WidgetType.WATER_TEMP,
        WidgetType.INTAKE_TEMP,
        WidgetType.CAT_TEMP,
        WidgetType.EGT,
        WidgetType.EXT_TEMP,
        WidgetType.BATT_TEMP -> true
        else -> false
    }

    /** Valeur affichée dans une tuile générique. */
    fun valueText(type: WidgetType, data: TelemetryData): String = when (type) {
        WidgetType.LAP_TIME -> formatMs(data.lapTimeMs)
        WidgetType.DELTA_CHRONO -> {
            val sign = if (data.deltaChronoMs >= 0) "+" else "−"
            sign + formatMs(kotlin.math.abs(data.deltaChronoMs))
        }
        WidgetType.GEAR -> if (data.gear <= 0) "N" else data.gear.toString()
        WidgetType.GEAR_PRE -> if (data.gearPre <= 0) "N" else data.gearPre.toString()
        else -> "%.${type.decimals}f".format(type.value(data))
    }

    fun unitText(type: WidgetType): String = when (type) {
        WidgetType.LAP_TIME,
        WidgetType.DELTA_CHRONO,
        WidgetType.GEAR,
        WidgetType.GEAR_PRE -> ""
        else -> type.unit
    }
}

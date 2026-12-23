package com.gtrack.ui.gtrack

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.gtrack.widgets.WidgetType

/**
 * Préférences locales de l'UI (seuils d'alerte + dernier circuit sélectionné).
 * Volontairement simple (SharedPreferences) : pas de dépendance supplémentaire pour l'écran de config.
 */
class GtPreferences(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var oilTempAlertC: Int
        get() = prefs.getInt(KEY_OIL, 115)
        set(value) = prefs.edit().putInt(KEY_OIL, value).apply()

    var waterTempAlertC: Int
        get() = prefs.getInt(KEY_WATER, 105)
        set(value) = prefs.edit().putInt(KEY_WATER, value).apply()

    var tireMinBar: Float
        get() = prefs.getFloat(KEY_TIRE_MIN, 1.8f)
        set(value) = prefs.edit().putFloat(KEY_TIRE_MIN, value).apply()

    var tireMaxBar: Float
        get() = prefs.getFloat(KEY_TIRE_MAX, 2.6f)
        set(value) = prefs.edit().putFloat(KEY_TIRE_MAX, value).apply()

    var tireTempWarnC: Int
        get() = prefs.getInt(KEY_TIRE_TEMP, 85)
        set(value) = prefs.edit().putInt(KEY_TIRE_TEMP, value).apply()

    var gearsTempAlertC: Int
        get() = prefs.getInt(KEY_GEARBOX, 125)
        set(value) = prefs.edit().putInt(KEY_GEARBOX, value).apply()

    var circuitId: String?
        get() = prefs.getString(KEY_CIRCUIT, null)
        set(value) = prefs.edit().putString(KEY_CIRCUIT, value).apply()

    var layoutId: String?
        get() = prefs.getString(KEY_LAYOUT, null)
        set(value) = prefs.edit().putString(KEY_LAYOUT, value).apply()

    var vehicleName: String
        get() = prefs.getString(KEY_VEHICLE, "Alpine A110") ?: "Alpine A110"
        set(value) = prefs.edit().putString(KEY_VEHICLE, value).apply()

    var page1Widgets: String?
        get() = prefs.getString(KEY_PAGE1, null)
        set(value) = prefs.edit().putString(KEY_PAGE1, value).apply()

    var page2Widgets: String?
        get() = prefs.getString(KEY_PAGE2, null)
        set(value) = prefs.edit().putString(KEY_PAGE2, value).apply()

    companion object {
        const val FILE = "gtrack_ui_v2"
        private const val KEY_OIL = "oil_temp_alert"
        private const val KEY_WATER = "water_temp_alert"
        private const val KEY_TIRE_MIN = "tire_min_bar"
        private const val KEY_TIRE_MAX = "tire_max_bar"
        private const val KEY_TIRE_TEMP = "tire_temp_warn"
        private const val KEY_GEARBOX = "gearbox_temp_alert"
        private const val KEY_CIRCUIT = "circuit_id"
        private const val KEY_LAYOUT = "layout_id"
        private const val KEY_VEHICLE = "vehicle_name"
        private const val KEY_PAGE1 = "page1_widgets"
        private const val KEY_PAGE2 = "page2_widgets"
    }
}

/** État observable des seuils, partagé entre toutes les pages. */
@Stable
class GtSettingsState(private val store: GtPreferences) {
    var oilTempAlertC by mutableIntStateOf(store.oilTempAlertC)
        private set
    var waterTempAlertC by mutableIntStateOf(store.waterTempAlertC)
        private set
    var tireMinBar by mutableStateOf(store.tireMinBar)
        private set
    var tireMaxBar by mutableStateOf(store.tireMaxBar)
        private set
    var tireTempWarnC by mutableIntStateOf(store.tireTempWarnC)
        private set
    var gearsTempAlertC by mutableIntStateOf(store.gearsTempAlertC)
        private set
    var circuitId by mutableStateOf(store.circuitId)
        private set
    var layoutId by mutableStateOf(store.layoutId)
        private set
    var vehicleName by mutableStateOf(store.vehicleName)
        private set
    var page1 by mutableStateOf(
        GtWidgets.normalizePage1(parseWidgets(store.page1Widgets))
    )
        private set
    var page2 by mutableStateOf(
        GtWidgets.normalizePage2(parseWidgets(store.page2Widgets))
    )
        private set

    private fun parseWidgets(raw: String?): List<WidgetType> =
        raw?.split(",")?.mapNotNull { WidgetType.fromId(it.trim()) } ?: emptyList()

    fun setWidget(page: Int, slot: Int, type: WidgetType) {
        if (page == 1) {
            val list = page1.toMutableList()
            if (slot in list.indices) list[slot] = type
            page1 = GtWidgets.normalizePage1(list)
            store.page1Widgets = page1.joinToString(",") { it.id }
        } else {
            val list = page2.toMutableList()
            if (slot in list.indices) list[slot] = type
            page2 = GtWidgets.normalizePage2(list)
            store.page2Widgets = page2.joinToString(",") { it.id }
        }
    }

    fun moveWidget(page: Int, slot: Int, delta: Int) {
        val list = if (page == 1) page1.toMutableList() else page2.toMutableList()
        val target = slot + delta
        if (slot !in list.indices || target !in list.indices) return
        val item = list.removeAt(slot)
        list.add(target, item)
        if (page == 1) {
            page1 = GtWidgets.normalizePage1(list)
            store.page1Widgets = page1.joinToString(",") { it.id }
        } else {
            page2 = GtWidgets.normalizePage2(list)
            store.page2Widgets = page2.joinToString(",") { it.id }
        }
    }

    fun resetPage(page: Int) {
        if (page == 1) {
            page1 = GtWidgets.defaultPage1()
            store.page1Widgets = page1.joinToString(",") { it.id }
        } else {
            page2 = GtWidgets.defaultPage2()
            store.page2Widgets = page2.joinToString(",") { it.id }
        }
    }

    fun setOilTempAlert(value: Int) {
        oilTempAlertC = value.coerceIn(80, 150)
        store.oilTempAlertC = oilTempAlertC
    }

    fun setWaterTempAlert(value: Int) {
        waterTempAlertC = value.coerceIn(60, 130)
        store.waterTempAlertC = waterTempAlertC
    }

    fun setTireRange(minBar: Float, maxBar: Float) {
        tireMinBar = minBar.coerceIn(0.8f, 2.4f)
        tireMaxBar = maxBar.coerceIn(tireMinBar + 0.1f, 3.4f)
        store.tireMinBar = tireMinBar
        store.tireMaxBar = tireMaxBar
    }

    fun setTireTempWarn(value: Int) {
        tireTempWarnC = value.coerceIn(40, 130)
        store.tireTempWarnC = tireTempWarnC
    }

    fun setGearboxTempAlert(value: Int) {
        gearsTempAlertC = value.coerceIn(80, 180)
        store.gearsTempAlertC = gearsTempAlertC
    }

    fun setCircuit(circuitId: String?, layoutId: String?) {
        this.circuitId = circuitId
        this.layoutId = layoutId
        store.circuitId = circuitId
        store.layoutId = layoutId
    }

    fun updateVehicleName(value: String) {
        vehicleName = value
        store.vehicleName = value
    }
}

@Composable
fun rememberGtSettings(): GtSettingsState {
    val context = LocalContext.current
    return remember { GtSettingsState(GtPreferences(context)) }
}


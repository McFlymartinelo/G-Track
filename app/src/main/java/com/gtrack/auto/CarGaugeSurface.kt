package com.gtrack.auto

import android.app.Presentation
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.view.Surface
import android.view.ViewGroup
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.gtrack.R
import com.gtrack.diagnostic.DiagnosticLog
import com.gtrack.ui.gtrack.CarGaugeContent
import com.gtrack.ui.gtrack.CarSafeArea

/**
 * Dessine les jauges Compose dans la surface fournie par Android Auto
 * (VirtualDisplay + Presentation, méthode décrite par la documentation Google).
 */
class CarGaugeSurface(
    private val carContext: CarContext,
    private val onEdgeTap: (Int) -> Unit,
    private val onFailure: (Throwable) -> Unit
) : SurfaceCallback {

    var pageIndex by mutableIntStateOf(0)

    private var area by mutableStateOf<CarSafeArea?>(null)
    private var width = 0
    private var height = 0
    private var stable: Rect? = null
    private var visible: Rect? = null
    private var hostSurface: Surface? = null
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var owner: ViewOwner? = null

    override fun onSurfaceAvailable(container: SurfaceContainer) {
        release()
        val surface = container.surface ?: return
        hostSurface = surface
        width = container.width
        height = container.height
        if (width <= 0 || height <= 0) return
        DiagnosticLog.fact("Surface", "${width}x$height, ${container.dpi} dpi")
        updateArea()
        try {
            show(surface, container.dpi)
        } catch (error: Exception) {
            DiagnosticLog.error("AUTO", "Affichage des jauges impossible", error)
            release()
            onFailure(error)
        }
    }

    private fun show(surface: Surface, dpi: Int) {
        val virtual = carContext.getSystemService(DisplayManager::class.java).createVirtualDisplay(
            "G-Track", width, height, dpi.coerceAtLeast(1), surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        ) ?: error("VirtualDisplay refusé")
        display = virtual
        val viewOwner = ViewOwner().also { owner = it }
        val compose = ComposeView(carContext).apply {
            setViewTreeLifecycleOwner(viewOwner)
            setViewTreeSavedStateRegistryOwner(viewOwner)
            setContent { area?.let { CarGaugeContent(pageIndex, it) } }
        }
        presentation = Presentation(carContext, virtual.display, R.style.Theme_GTrack).apply {
            window?.decorView?.let {
                it.setViewTreeLifecycleOwner(viewOwner)
                it.setViewTreeSavedStateRegistryOwner(viewOwner)
            }
            setContentView(
                compose,
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            )
            show()
        }
        DiagnosticLog.log("AUTO", "Jauges affichées")
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        visible = Rect(visibleArea)
        DiagnosticLog.fact("Zone visible", visibleArea.toShortString())
        updateArea()
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        stable = Rect(stableArea)
        DiagnosticLog.fact("Zone stable", stableArea.toShortString())
        updateArea()
    }

    /** Zone stable d'abord : elle évite que les jauges sautent quand les boutons apparaissent. */
    private fun updateArea() {
        if (width <= 0 || height <= 0) return
        val full = Rect(0, 0, width, height)
        val chosen = listOfNotNull(stable, visible).firstOrNull { it.usableIn(full) } ?: full
        area = CarSafeArea(chosen.left, chosen.top, chosen.right, chosen.bottom)
    }

    private fun Rect.usableIn(full: Rect): Boolean =
        !isEmpty && full.contains(this) && width() >= full.width() / 2 && height() >= full.height() / 2

    override fun onClick(x: Float, y: Float) {
        if (width <= 0) return
        when {
            x < width * EDGE -> onEdgeTap(-1)
            x > width * (1 - EDGE) -> onEdgeTap(1)
        }
    }

    override fun onSurfaceDestroyed(container: SurfaceContainer) {
        DiagnosticLog.log("AUTO", "Surface retirée")
        release()
    }

    fun release() {
        owner?.destroy()
        owner = null
        try {
            presentation?.dismiss()
        } catch (_: Exception) {
        }
        presentation = null
        display?.release()
        display = null
        hostSurface?.release()
        hostSurface = null
    }

    /** Cycle de vie exigé par ComposeView hors d'une activité. */
    private class ViewOwner : SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry get() = saved.savedStateRegistry

        init {
            saved.performRestore(Bundle())
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun destroy() {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }

    private companion object {
        const val EDGE = 0.2f
    }
}

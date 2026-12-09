package com.example.orcaspatial.p56f38d9d

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.orcaspatial.p56f38d9d.ui.AgentOrbitWindow
import com.example.orcaspatial.p56f38d9d.ui.Containers
import com.example.orcaspatial.p56f38d9d.ui.OrbitVolume
import com.example.orcaspatial.p56f38d9d.ui.WorkbenchWindow
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.Form
import com.pico.spatial.ui.foundation.dsl.Placement
import com.pico.spatial.ui.foundation.dsl.PlacementContext
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.WindowContainer
import com.pico.spatial.ui.foundation.dsl.WindowContainerSize
import com.pico.spatial.ui.foundation.dsl.WorldScale
import com.pico.spatial.ui.platform.resize.ContainerResizeType

/**
 * Spatial layout of Orca Spatial:
 * - Workbench (default, Planar): the full Orca desktop UI (Orca Web) — opened at launch.
 * - Extra Workbench (Planar, many instances): more "monitors" for other worktrees.
 * - Agent Orbit (Volumetric): the 3D constellation of agents and their attention cues.
 */
fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        DefaultWindowContainer {
            PicoTheme {
                Box(
                    Modifier
                        .windowConstraints(minWidth = 960.dp, minHeight = 600.dp, maxWidth = 2560.dp, maxHeight = 1600.dp)
                        .fillMaxSize(),
                ) {
                    WorkbenchWindow(isPrimary = true)
                }
            }
        }

        WindowContainer(
            id = Containers.WORKBENCH_EXTRA,
            form = Form.Planar,
            defaultSize = WindowContainerSize(1280.dp, 800.dp, 640.dp),
            resizeType = ContainerResizeType.ContentSize,
            placement = { besideFocused(Placement.Orientation.Right) },
        ) {
            // "New window" passes the opener's server (a home URL only); a restored window has none.
            val openHomeUrl = bundle?.getString(Containers.EXTRA_HOME_URL)
            PicoTheme {
                Box(
                    Modifier
                        .windowConstraints(minWidth = 960.dp, minHeight = 600.dp, maxWidth = 2560.dp, maxHeight = 1600.dp)
                        .fillMaxSize(),
                ) {
                    WorkbenchWindow(isPrimary = false, openHomeUrl = openHomeUrl)
                }
            }
        }

        WindowContainer(
            id = Containers.AGENT_ORBIT,
            form = Form.Volumetric,
            defaultSize = WindowContainerSize(OrbitVolume.width, OrbitVolume.height, OrbitVolume.depth),
            // A physical object on your desk: keep its real size as it moves away.
            worldScale = WorldScale.Fixed,
            enableMaterialBackground = false,
            // Open beside the Workbench instead of on top of it.
            placement = { besideFocused(Placement.Orientation.Right) },
        ) {
            PicoTheme {
                // Resizable between half and twice its default size; the scene scales with it.
                Box(
                    Modifier
                        .windowConstraints(
                            minWidth = OrbitVolume.width / 2,
                            minHeight = OrbitVolume.height / 2,
                            maxWidth = OrbitVolume.width * 2,
                            maxHeight = OrbitVolume.height * 2,
                            minDepth = OrbitVolume.depth / 2,
                            maxDepth = OrbitVolume.depth * 2,
                        )
                        .fillMaxSize(),
                ) {
                    AgentOrbitWindow()
                }
            }
        }
    }

/** Places a new window next to the focused window (or the main Workbench), else lets the system decide. */
private fun PlacementContext.besideFocused(orientation: Placement.Orientation): Placement {
    val anchor = containers.firstOrNull { it.state.isFocused }
        ?: containers.firstOrNull { it.id == Containers.WORKBENCH_PRIMARY }
    return anchor?.let { Placement.placement(it, orientation, Dp.Unspecified) } ?: Placement.none()
}

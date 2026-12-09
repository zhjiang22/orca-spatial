package com.example.orcaspatial.p56f38d9d.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrbLabelTest {
    /** The orbit's rule: a label hides while it sits over the core, unless its orb always shows it. */
    private fun hidden(parked: Boolean, selected: Boolean, across: Float, height: Float) =
        !OrbVisuals.labelAlwaysShown(parked, selected) && OrbVisuals.labelCoversCore(across, height)

    /** An orb at the front of the results ring, straight in front of the core (the tilt dips it below the core). */
    private val acrossFront = 0f
    private val heightFront = -0.08f

    @Test
    fun aSelectedOrbKeepsItsLabelWhereverItStops() {
        // A selected orb holds still: stopped in front of the core, its label used to stay hidden
        // until the user deselected it.
        assertTrue(OrbVisuals.labelCoversCore(acrossFront, heightFront))
        assertFalse(hidden(parked = false, selected = true, acrossFront, heightFront))
        assertTrue("an unselected orb passing there still hides its label", hidden(parked = false, selected = false, acrossFront, heightFront))
    }

    @Test
    fun parkedOrbsAlwaysShowTheirLabel() {
        assertTrue(OrbVisuals.labelAlwaysShown(parked = true, selected = false))
        assertFalse(hidden(parked = true, selected = false, acrossFront, heightFront))
    }

    @Test
    fun aLabelCoversTheCoreOnlyWhileItsOrbIsOverTheCore() {
        assertTrue(OrbVisuals.labelCoversCore(0.05f, heightFront))
        assertFalse("beside the core", OrbVisuals.labelCoversCore(OrbVisuals.LABEL_CORE_HALF_WIDTH, heightFront))
        assertFalse("high enough that the label clears the core", OrbVisuals.labelCoversCore(0f, 0.05f))
        assertFalse("low enough that the label stays below the core", OrbVisuals.labelCoversCore(0f, -0.2f))
    }
}

package com.example.orcaspatial.p56f38d9d.core

import kotlin.math.max

/**
 * Live attention that ends a sample preview (design §4.3), counted for the log: [requests] live
 * agents that started needing the user, and [reminders] pop-ups and reminder chimes that came due
 * for live agents already waiting.
 *
 * The user may turn the sample agents on while live data comes in, but samples must never hide a
 * real agent that needs the user. So the live attention ladder keeps running behind a preview, and
 * [of] sorts what it asks for. Anything about a live agent needing the user ends the preview, and
 * then goes out as if there had been no preview: a flash with a NEEDS_YOU cue (a new request, one
 * asked again, or a snooze that ran out; quiet mode and muted worktrees keep these flashes), a
 * NEEDS_YOU chime, or a pop-up. Finishes and failures do not end it: they are dropped, and the
 * live agents show their new state, without a cue, once the preview ends. A waiting agent the user
 * has handled or snoozed, one already waiting when the source connected, and one whose reminders
 * quiet mode or a muted worktree holds back have nothing due, so they never end a preview.
 */
data class PreviewInterruption(val requests: Int, val reminders: Int) {
    companion object {
        /** What in the live ladder's [actions] ends a sample preview; null when nothing does. */
        fun of(actions: List<AttentionAction>): PreviewInterruption? {
            var flashed = 0
            var chimed = 0
            var reminders = 0
            for (action in actions) {
                when (action) {
                    is AttentionAction.Flash -> flashed += action.cues.values.count { it == AttentionCue.NEEDS_YOU }
                    is AttentionAction.Chime -> if (action.cue == AttentionCue.NEEDS_YOU) {
                        if (action.reminder) reminders++ else chimed = max(chimed, action.count)
                    }
                    is AttentionAction.Nudge -> reminders++
                }
            }
            // A request's chime stands for agents its batch flashed: it adds none of its own.
            val requests = max(flashed, chimed)
            return if (requests == 0 && reminders == 0) null else PreviewInterruption(requests, reminders)
        }
    }
}

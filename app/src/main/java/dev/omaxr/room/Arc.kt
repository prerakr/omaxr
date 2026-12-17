package dev.omaxr.room

import com.meta.spatial.core.Pose
import com.meta.spatial.core.Vector3
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Places on an arc around the user's head, as Meta's comfort guidance puts panels: each the same
 * distance from the eyes (a curved workspace, so no panel's far edge drifts out of focus), a little
 * below eye level, turned to face them, and within comfortable neck turn.
 *
 * Angles are degrees: yaw to the right of the facing direction, drop below eye level.
 */
object Arc {
  /** Reading distance for terminals: 1.2–1.5 m keeps vergence and focus comfortable. */
  const val TERMINAL_DISTANCE_M = 1.2f
  /** Eyes rest 10–20° below level; a working panel sits just under it. */
  const val WORK_DROP_DEG = 8f
  /** How far left or right a panel may go before the neck has to work: about 55–70°. */
  const val LIMIT_DEG = 70f
  const val GAP_M = 0.08f

  fun point(head: Pose, forward: Vector3, distance: Float, yawDeg: Float, dropDeg: Float): Vector3 {
    val yaw = Math.toRadians(yawDeg.toDouble())
    val drop = Math.toRadians(dropDeg.toDouble())
    val right = Placement.right(forward)
    val dir = forward * cos(yaw).toFloat() + right * sin(yaw).toFloat()
    return head.t + dir * (distance * cos(drop).toFloat()) + Vector3(0f, -(distance * sin(drop)).toFloat(), 0f)
  }

  /** A panel's pose on the arc, facing the eyes. */
  fun pose(head: Pose, forward: Vector3, distance: Float, yawDeg: Float, dropDeg: Float): Pose =
      Placement.facing(head, point(head, forward, distance, yawDeg, dropDeg), tilt = true)

  /** Where [position] is, in degrees right of [forward], seen from [head]. */
  fun yawOf(head: Pose, forward: Vector3, position: Vector3): Float {
    val d = position - head.t
    val right = Placement.right(forward)
    return Math.toDegrees(atan2((d.x * right.x + d.z * right.z).toDouble(), (d.x * forward.x + d.z * forward.z).toDouble())).toFloat()
  }

  /** Degrees of view a panel [width] metres wide takes at [distance], with half a gap on each side. */
  fun span(width: Float, distance: Float): Float = Math.toDegrees(2 * atan(((width + GAP_M) / 2 / distance).toDouble())).toFloat()

  /** A panel already on the arc: its yaw and width. */
  data class Taken(val yaw: Float, val width: Float)

  /**
   * The free yaw nearest [start] for a panel [width] wide at [distance]: [start] itself, then a step
   * at a time to the right and to the left, [rightFirst] or not, within ±[LIMIT_DEG]. If none is free,
   * [start] anyway: overlapping beats putting it behind the user.
   */
  fun freeYaw(start: Float, width: Float, distance: Float, taken: List<Taken>, rightFirst: Boolean = true): Float {
    val step = span(width, distance) / 2
    fun free(yaw: Float) = abs(yaw) <= LIMIT_DEG && taken.none { abs(it.yaw - yaw) < (span(width, distance) + span(it.width, distance)) / 2 - 0.5f }
    if (free(start)) return start
    for (k in 1..24) {
      val a = start + k * step
      val b = start - k * step
      for (yaw in if (rightFirst) listOf(a, b) else listOf(b, a)) if (free(yaw)) return yaw
    }
    return start
  }

  /** Yaws for [widths] side by side, centred on straight ahead. */
  fun row(widths: List<Float>, distance: Float): List<Float> {
    val spans = widths.map { span(it, distance) }
    var yaw = -spans.sum() / 2
    return spans.map { s -> (yaw + s / 2).also { yaw += s } }
  }
}

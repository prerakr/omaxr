package dev.omaxr.room

import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.Query
import com.meta.spatial.core.SystemBase
import com.meta.spatial.core.SystemManager
import com.meta.spatial.core.Vector3
import com.meta.spatial.mruk.MRUKAnchor
import com.meta.spatial.mruk.MRUKFeature
import com.meta.spatial.mruk.MRUKLabel
import com.meta.spatial.mruk.MRUKPlane
import com.meta.spatial.mruk.hasLabel
import com.meta.spatial.runtime.ButtonBits
import com.meta.spatial.toolkit.Controller
import com.meta.spatial.toolkit.PlayerBodyAttachmentSystem
import com.meta.spatial.toolkit.Transform

/** Room geometry helpers: where the user's head is and where things go relative to it and the room. */
object Placement {

  /** The headset's pose in the scene, or null until tracking reports one. */
  fun head(systemManager: SystemManager): Pose? {
    val head =
        systemManager.tryFindSystem<PlayerBodyAttachmentSystem>()?.tryGetLocalPlayerAvatarBody()?.head
            ?: return null
    val pose = head.tryGetComponent<Transform>()?.transform ?: return null
    // Right after start or resume the head reads as the origin for a few frames. With a floor-level
    // reference space a real head is well above the floor, sitting or standing.
    return if (pose.t.y < 0.4f) null else pose
  }

  /** The direction the user faces, flattened to the floor. */
  fun forward(head: Pose): Vector3 = (head.q * Vector3(0f, 0f, 1f)).setY(0f).normalize()

  /** To the user's right, on the floor. */
  fun right(forward: Vector3): Vector3 = Vector3(forward.z, 0f, -forward.x)

  /**
   * A pose at [position] turned to face the user. Upright unless [tilt], which also leans it back to
   * face their eyes: for a panel well below eye level, like one on a desk.
   */
  fun facing(head: Pose, position: Vector3, tilt: Boolean = false): Pose {
    val look = if (tilt) position - head.t else (position - head.t).setY(0f)
    return Pose(position, Quaternion.lookRotation(if (look.length() < 1e-3f) forward(head) else look.normalize()))
  }

  /** The table in the room scan nearest the user, or null when the scan has none. */
  fun nearestTable(mruk: MRUKFeature, head: Pose): Entity? =
      mruk.rooms
          .flatMap { it.anchors }
          .filter { it.getComponent<MRUKAnchor>().hasLabel(MRUKLabel.TABLE) && it.tryGetComponent<MRUKPlane>() != null }
          .minByOrNull { (it.getComponent<Transform>().transform.t - head.t).length() }

  /**
   * Where a panel of [height] metres stands on [table]: on the table top near [target], kept [margin]
   * metres in from its edges, its bottom edge just above the surface.
   */
  fun onTable(table: Entity, target: Vector3, height: Float, margin: Float = 0.12f): Vector3 {
    val pose = table.getComponent<Transform>().transform
    val plane = table.getComponent<MRUKPlane>()
    // Table planes lie in their anchor's local XY; clamp there, then come back to the room.
    val local = pose.inverse() * target
    val x = clampInside(local.x, plane.min.x, plane.max.x, margin)
    val y = clampInside(local.y, plane.min.y, plane.max.y, margin)
    val top = pose * Vector3(x, y, 0f)
    return Vector3(top.x, top.y + height / 2f + 0.01f, top.z)
  }

  private fun clampInside(v: Float, min: Float, max: Float, margin: Float): Float =
      if (max - min <= 2 * margin) (min + max) / 2f else v.coerceIn(min + margin, max - margin)
}

/** Runs [step] every frame until it returns true. */
class UntilDone(private val step: () -> Boolean) : SystemBase() {
  private var done = false

  fun reset() {
    done = false
  }

  override fun execute() {
    if (!done) done = step()
  }
}

/**
 * Calls [onPress] when ☰ is pressed: on the left controller, or the menu Horizon OS shows on the left
 * palm with hand tracking (look at your palm, pinch). Checks every controller entity: with hand
 * tracking the menu arrives on a controller-type entity, not on the avatar's left hand (a hand).
 */
class MenuButton(private val onPress: () -> Unit) : SystemBase() {
  override fun execute() {
    val menu = ButtonBits.ButtonMenu
    for (entity in Query.where { has(Controller.id) }.eval()) {
      val controller = entity.tryGetComponent<Controller>() ?: continue
      if (controller.buttonState and controller.changedButtons and menu != 0) onPress()
    }
  }
}

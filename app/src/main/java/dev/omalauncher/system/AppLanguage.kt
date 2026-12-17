// omaxr stand-in for Omalauncher's system/AppLanguage: the headset's layout direction.
package dev.omalauncher.system

import android.text.TextUtils
import android.view.View
import java.util.Locale

object AppLanguage {
    val rightToLeft: Boolean get() = TextUtils.getLayoutDirectionFromLocale(Locale.getDefault()) == View.LAYOUT_DIRECTION_RTL
}

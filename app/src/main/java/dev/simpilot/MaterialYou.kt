package dev.simpilot

import android.content.Context
import android.os.Build

internal fun isMaterialYouSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

internal fun isMaterialYouEnabled(context: Context): Boolean =
    context.getSharedPreferences("app_ui", Context.MODE_PRIVATE).getBoolean("dynamic", true)

internal fun setMaterialYouEnabled(context: Context, enabled: Boolean) {
    context
        .getSharedPreferences("app_ui", Context.MODE_PRIVATE)
        .edit()
        .putBoolean("dynamic", enabled)
        .apply()
}

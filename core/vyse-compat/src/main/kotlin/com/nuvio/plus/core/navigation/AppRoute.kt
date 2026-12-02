package com.nuvio.plus.core.navigation

import androidx.navigation3.runtime.NavKey

interface AppRoute : NavKey {
    val title: String?
        get() = null

    val subtitle: String?
        get() = null

    val hidesNavigationBar: Boolean
        get() = false

    val navigationIdentity: String
        get() = toString()
}

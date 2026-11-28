package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object AppsRoute

@Serializable
data object IconPackRoute

@Serializable
data object StudioRoute

@Serializable
data object MyPackRoute

@Serializable
data class AppDetailRoute(val packageName: String)

@Serializable
data class WorkbenchRoute(val packageName: String)


package com.trackdaybuddy.app.screens

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.trackdaybuddy.app.AppPrefs
import com.trackdaybuddy.app.HomeController
import com.trackdaybuddy.app.SessionsController
import com.trackdaybuddy.app.ToolsController

/**
 * Where each screen goes. A ride is passed by path, as the activities did, and the
 * debrief, lap and map all read it through the same cache.
 */
@Composable
internal fun AppNav(
    home: HomeController,
    sessions: SessionsController,
    tools: ToolsController,
    prefs: AppPrefs,
) {
    val nav = rememberNavController()
    NavHost(nav, startDestination = "main") {
        composable("main") {
            AppShell(
                home = home,
                sessions = sessions,
                onOpenSession = { row -> nav.navigate("debrief/" + Uri.encode(sessions.fileOf(row.entry).absolutePath)) },
                onOpenSettings = { nav.navigate("settings") },
            )
        }
        composable("debrief/{path}", listOf(navArgument("path") { type = NavType.StringType })) { entry ->
            val path = entry.arguments?.getString("path").orEmpty()
            DebriefPage(
                path = path,
                onBack = { nav.popBackStack() },
                onOpenLap = { lap, total ->
                    nav.navigate("lap/${Uri.encode(path)}/${lap.lapIndex}/${lap.number}/$total")
                },
                onOpenMap = { nav.navigate("map/" + Uri.encode(path)) },
            )
        }
        composable(
            "lap/{path}/{index}/{position}/{total}",
            listOf(
                navArgument("path") { type = NavType.StringType },
                navArgument("index") { type = NavType.IntType },
                navArgument("position") { type = NavType.IntType },
                navArgument("total") { type = NavType.IntType },
            ),
        ) { entry ->
            val a = entry.arguments!!
            LapDetailPage(
                path = a.getString("path").orEmpty(),
                lapIndex = a.getInt("index"),
                position = a.getInt("position"),
                total = a.getInt("total"),
                onBack = { nav.popBackStack() },
            )
        }
        composable("map/{path}", listOf(navArgument("path") { type = NavType.StringType })) { entry ->
            MapPage(entry.arguments?.getString("path").orEmpty(), onBack = { nav.popBackStack() })
        }
        composable("settings") {
            SettingsPage(
                home, sessions, tools, prefs,
                onOpenChecklist = { nav.navigate("checklist") },
                onBack = { nav.popBackStack() },
            )
        }
        composable("checklist") { ChecklistPage(onBack = { nav.popBackStack() }) }
    }
}

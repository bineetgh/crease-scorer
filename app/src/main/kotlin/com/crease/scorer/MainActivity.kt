package com.crease.scorer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.crease.scorer.data.Repository
import com.crease.scorer.ui.CreaseTheme
import com.crease.scorer.ui.HomeScreen
import com.crease.scorer.ui.ScorecardScreen
import com.crease.scorer.ui.ScoringScreen
import com.crease.scorer.ui.SetupScreen
import com.crease.scorer.ui.TeamScreen
import com.crease.scorer.ui.TeamsScreen
import com.crease.scorer.ui.VenuesScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repository = (application as CreaseApp).repository
        setContent { CreaseTheme { CreaseNavigation(repository) } }
    }
}

@Composable
private fun CreaseNavigation(repository: Repository) {
    val nav = rememberNavController()
    val back: () -> Unit = { nav.popBackStack() }
    val idArgument = listOf(navArgument("id") { type = NavType.LongType })

    NavHost(navController = nav, startDestination = "home") {
        composable("home") {
            HomeScreen(
                repository,
                onNewMatch = { nav.navigate("setup") },
                onOpenMatch = { nav.navigate("match/$it") },
                onTeams = { nav.navigate("teams") },
                onVenues = { nav.navigate("venues") },
            )
        }
        composable("setup") {
            SetupScreen(repository, onBack = back, onCreated = { id ->
                nav.navigate("match/$id") { popUpTo("home") }
            })
        }
        composable("match/{id}", idArgument) { entry ->
            val id = entry.arguments!!.getLong("id")
            ScoringScreen(repository, id, onBack = back, onScorecard = { nav.navigate("card/$id") })
        }
        composable("card/{id}", idArgument) { entry ->
            ScorecardScreen(repository, entry.arguments!!.getLong("id"), onBack = back)
        }
        composable("teams") {
            TeamsScreen(repository, onBack = back, onOpen = { nav.navigate("team/$it") })
        }
        composable("team/{id}", idArgument) { entry ->
            TeamScreen(repository, entry.arguments!!.getLong("id"), onBack = back)
        }
        composable("venues") { VenuesScreen(repository, onBack = back) }
    }
}

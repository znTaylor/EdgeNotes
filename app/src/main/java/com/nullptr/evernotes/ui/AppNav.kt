package com.nullptr.evernotes.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.ui.companion.CompanionScreen
import com.nullptr.evernotes.ui.companion.CompanionViewModel
import com.nullptr.evernotes.ui.home.HomeScreen
import com.nullptr.evernotes.ui.home.HomeViewModel
import com.nullptr.evernotes.ui.login.LoginScreen
import com.nullptr.evernotes.ui.login.LoginViewModel
import com.nullptr.evernotes.ui.note.NoteScreen
import com.nullptr.evernotes.ui.note.NoteViewModel
import com.nullptr.evernotes.ui.settings.SettingsScreen
import com.nullptr.evernotes.ui.settings.SettingsViewModel
import com.nullptr.evernotes.ui.share.ShareImportDialog
import kotlinx.serialization.Serializable

@Serializable
object LoginRoute

@Serializable
object HomeRoute

@Serializable
data class NoteRoute(val id: String, val edit: Boolean)

@Serializable
object SettingsRoute

@Serializable
data class CompanionRoute(val focusMemoId: String? = null)

@Composable
fun AppNav(container: AppContainer, nav: NavHostController = rememberNavController()) {
    val session by container.sessions.session.collectAsState()
    val signedIn = session != null

    // Session changes (login, logout, expiry) reset the back stack.
    var shownSignedIn by remember { mutableStateOf(signedIn) }
    LaunchedEffect(signedIn) {
        if (signedIn == shownSignedIn) return@LaunchedEffect
        shownSignedIn = signedIn
        val target: Any = if (signedIn) HomeRoute else LoginRoute
        nav.navigate(target) { popUpTo(nav.graph.id) { inclusive = true } }
    }

    NavHost(navController = nav, startDestination = if (signedIn) HomeRoute else LoginRoute) {
        composable<LoginRoute> {
            LoginScreen(viewModel { LoginViewModel(container) })
        }
        composable<HomeRoute> {
            HomeScreen(
                vm = viewModel { HomeViewModel(container) },
                onOpenNote = { id, edit -> nav.navigate(NoteRoute(id, edit)) },
                onOpenSettings = { nav.navigate(SettingsRoute) },
                onOpenCompanion = { nav.navigate(CompanionRoute()) },
            )
        }
        composable<NoteRoute> { entry ->
            val route = entry.toRoute<NoteRoute>()
            NoteScreen(
                vm = viewModel { NoteViewModel(container, route.id, route.edit) },
                container = container,
                onBack = { nav.popBackStack() },
                onOpenNote = { targetId -> nav.navigate(NoteRoute(targetId, edit = false)) },
                onOpenCompanion = { memoId -> nav.navigate(CompanionRoute(focusMemoId = memoId)) },
            )
        }
        composable<SettingsRoute> {
            SettingsScreen(viewModel { SettingsViewModel(container) }, onBack = { nav.popBackStack() })
        }
        composable<CompanionRoute> { entry ->
            val route = entry.toRoute<CompanionRoute>()
            CompanionScreen(
                vm = viewModel { CompanionViewModel(container, route.focusMemoId) },
                onBack = { nav.popBackStack() },
                onOpenNote = { targetId -> nav.navigate(NoteRoute(targetId, edit = false)) },
            )
        }
    }

    val pendingShare by container.pendingShare.collectAsState()
    val currentSession = session
    val activeShare = pendingShare
    if (currentSession != null && activeShare != null) {
        ShareImportDialog(
            payload = activeShare,
            session = currentSession,
            container = container,
            onSaved = { memoId ->
                container.clearShare(activeShare.id)
                nav.navigate(NoteRoute(memoId, edit = false))
            },
            onDismiss = {
                container.clearShare(activeShare.id)
            },
        )
    }
}

package eu.privatregnskap.app.ui.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import eu.privatregnskap.app.ui.auth.AppLockViewModel
import eu.privatregnskap.app.ui.auth.AuthViewModel
import eu.privatregnskap.app.ui.auth.ForgotPasswordScreen
import eu.privatregnskap.app.ui.auth.LockScreen
import eu.privatregnskap.app.ui.auth.LoginScreen
import eu.privatregnskap.app.ui.main.MainScreen

sealed class Screen(val route: String) {
    object Login : Screen("auth/login")
    object ForgotPassword : Screen("auth/forgot-password")
    object Main : Screen("main")
    object Lock : Screen("lock")
}

@Composable
fun PrivatregnskapNavGraph(initialFileUri: Uri? = null) {
    val rootNavController = rememberNavController()
    val authViewModel: AuthViewModel = hiltViewModel()
    val appLockViewModel: AppLockViewModel = hiltViewModel()
    // Starts from the stored token, not false: with false the logout effect
    // below sent a logged-in user from Main to the login screen on every start
    val loggedInAtStart = remember { authViewModel.isLoggedInNow() }
    val isLoggedIn by authViewModel.isLoggedIn.collectAsStateWithLifecycle(initialValue = loggedInAtStart)
    val isLocked by appLockViewModel.isLocked.collectAsStateWithLifecycle()

    // Fixed at first composition. Derived from isLoggedIn it flipped to Main the
    // moment login stored the token, NavHost rebuilt its graph, and the login
    // screen went away with the biometric offer still open on it.
    val startDestination = remember {
        if (loggedInAtStart) Screen.Main.route else Screen.Login.route
    }

    // Navigate to login whenever the session expires or user logs out
    LaunchedEffect(isLoggedIn) {
        if (!isLoggedIn) {
            val currentRoute = rootNavController.currentDestination?.route
            if (currentRoute != null && currentRoute != Screen.Login.route) {
                rootNavController.navigate(Screen.Login.route) {
                    popUpTo(0) { inclusive = true }
                }
            }
        }
    }

    // Navigate to lock screen when app is locked and user is logged in.
    // Never from the login screens: the token is stored before login finishes
    // (it still fetches the user), so isLoggedIn turns true while the app is
    // still locked, and the user who just typed a password would land on the
    // lock screen. Login unlocks the app itself.
    LaunchedEffect(isLoggedIn, isLocked) {
        if (isLoggedIn && isLocked) {
            val currentRoute = rootNavController.currentDestination?.route
            if (currentRoute != null && currentRoute != Screen.Lock.route &&
                currentRoute != Screen.Login.route && currentRoute != Screen.ForgotPassword.route) {
                rootNavController.navigate(Screen.Lock.route)
            }
        }
    }

    NavHost(navController = rootNavController, startDestination = startDestination) {
        composable(Screen.Login.route) {
            LoginScreen(
                onLoginSuccess = {
                    appLockViewModel.unlock()
                    rootNavController.navigate(Screen.Main.route) {
                        popUpTo(Screen.Login.route) { inclusive = true }
                    }
                },
                onNavigateToForgotPassword = {
                    rootNavController.navigate(Screen.ForgotPassword.route)
                }
            )
        }

        composable(Screen.ForgotPassword.route) {
            ForgotPasswordScreen(
                onBack = { rootNavController.popBackStack() }
            )
        }

        composable(Screen.Main.route) {
            MainScreen(
                initialFileUri = initialFileUri,
                onLogout = {
                    rootNavController.navigate(Screen.Login.route) {
                        popUpTo(Screen.Main.route) { inclusive = true }
                    }
                }
            )
        }

        composable(Screen.Lock.route) {
            LockScreen(
                onUnlocked = {
                    appLockViewModel.unlock()
                    rootNavController.popBackStack()
                }
            )
        }
    }
}

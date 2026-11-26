package app.paceon.feature.profile

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable

/** The signed-in user's profile; pushed on top of the calling screen. */
@Serializable data object ProfileRoute

@Serializable internal data object PrivacyRoute

/** [onSignedOut] runs when the session ends (sign out, account deletion, revoked by the server); it should leave these screens. */
fun NavGraphBuilder.profileScreens(navController: NavController, onSignedOut: () -> Unit) {
    composable<ProfileRoute> {
        ProfileScreen(
            onBack = { navController.popBackStack() },
            onPrivacy = { navController.navigate(PrivacyRoute) },
            onSignedOut = onSignedOut,
        )
    }
    composable<PrivacyRoute> { PrivacyScreen(onBack = { navController.popBackStack() }) }
}

package org.stypox.dicio.ui.nav

import android.content.Intent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch
import org.stypox.dicio.R
import org.stypox.dicio.io.input.stt_popup.SttPopupActivity
import org.stypox.dicio.settings.MainSettingsScreen
import org.stypox.dicio.settings.SkillSettingsScreen
import org.stypox.dicio.skills.driving.DrivingInfo
import org.stypox.dicio.ui.about.AboutScreen
import org.stypox.dicio.ui.driving.DrivingControlCenterScreen
import org.stypox.dicio.ui.driving.DrivingHudScreen
import org.stypox.dicio.ui.home.HomeScreen

@Composable
fun Navigation() {
    val navController = rememberNavController()
    DisposableEffect(navController) {
        DrivingInfo.onOpenDrivingHud = {
            navController.navigate(DrivingHud)
        }
        onDispose {
            DrivingInfo.onOpenDrivingHud = null
        }
    }
    val backIcon = @Composable {
        IconButton(
            onClick = { navController.navigateUp() }
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.back),
            )
        }
    }

    NavHost(navController = navController, startDestination = Home) {
        composable<Home> {
            val context = LocalContext.current
            ScreenWithDrawer(
                onSettingsClick = { navController.navigate(MainSettings) },
                onAboutClick = { navController.navigate(About) },
                onSpeechToTextPopupClick = {
                    val intent = Intent(context, SttPopupActivity::class.java)
                    context.startActivity(intent)
                },
                onDrivingHudClick = { navController.navigate(DrivingHud) },
                onDrivingControlCenterClick = { navController.navigate(DrivingControlCenter) },
            ) {
                HomeScreen(
                    navigationIcon = it,
                    onOpenDrivingHud = { navController.navigate(DrivingHud) },
                )
            }
        }

        composable<MainSettings> {
            MainSettingsScreen(
                navigationIcon = backIcon,
                navigateToSkillSettings = { navController.navigate(SkillSettings) },
                navigateToDrivingHud = { navController.navigate(DrivingHud) },
                navigateToDrivingControlCenter = { navController.navigate(DrivingControlCenter) },
            )
        }

        composable<SkillSettings> {
            SkillSettingsScreen(navigationIcon = backIcon)
        }

        composable<About> {
            AboutScreen(navigationIcon = backIcon)
        }

        composable<DrivingHud> {
            DrivingHudScreen(
                navigationIcon = backIcon,
                onOpenControlCenter = { navController.navigate(DrivingControlCenter) },
            )
        }

        composable<DrivingControlCenter> {
            DrivingControlCenterScreen(navigationIcon = backIcon)
        }
    }
}

@Composable
fun ScreenWithDrawer(
    onSettingsClick: () -> Unit,
    onAboutClick: () -> Unit,
    onSpeechToTextPopupClick: () -> Unit,
    onDrivingHudClick: () -> Unit = {},
    onDrivingControlCenterClick: () -> Unit = {},
    screen: @Composable (navigationIcon: @Composable () -> Unit) -> Unit
) {
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            DrawerContent(
                onSettingsClick = onSettingsClick,
                onAboutClick = onAboutClick,
                onSpeechToTextPopupClick = onSpeechToTextPopupClick,
                onDrivingHudClick = onDrivingHudClick,
                onDrivingControlCenterClick = onDrivingControlCenterClick,
                closeDrawer = {
                    scope.launch {
                        drawerState.close()
                    }
                }
            )
        },
    ) {
        screen {
            AppBarDrawerIcon(
                onDrawerClick = {
                    scope.launch {
                        drawerState.apply {
                            if (isClosed) open() else close()
                        }
                    }
                },
                isClosed = drawerState.isClosed,
            )
        }
    }
}

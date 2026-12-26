package org.windsandroidapp.project.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import org.windsandroidapp.project.ui.convert.FileConvertScreen
import org.windsandroidapp.project.ui.home.HomeScreen
import org.windsandroidapp.project.ui.idphoto.IdPhotoScreen
import org.windsandroidapp.project.ui.monitor.MonitorScreen
import org.windsandroidapp.project.ui.note.NoteDetailScreen
import org.windsandroidapp.project.ui.note.NoteEditScreen
import org.windsandroidapp.project.ui.note.NoteListScreen
import org.windsandroidapp.project.ui.password.PasswordDetailScreen
import org.windsandroidapp.project.ui.password.PasswordEditScreen
import org.windsandroidapp.project.ui.password.PasswordListScreen
import org.windsandroidapp.project.ui.photoclean.PhotoCleanScreen
import org.windsandroidapp.project.ui.settings.SettingsScreen
import org.windsandroidapp.project.ui.vault.VaultScreen

object Routes {
    const val HOME = "home"
    const val PASSWORD_LIST = "password_list"
    const val PASSWORD_DETAIL = "password_detail/{id}"
    const val PASSWORD_EDIT = "password_edit?id={id}&folderId={folderId}"
    const val NOTE_LIST = "note_list"
    const val NOTE_DETAIL = "note_detail/{id}"
    const val NOTE_EDIT = "note_edit?id={id}&folderId={folderId}"
    const val MONITOR = "monitor"
    const val ID_PHOTO = "id_photo"
    const val FILE_CONVERT = "file_convert"
    const val PHOTO_CLEAN = "photo_clean"
    const val VAULT = "vault"
    const val SETTINGS = "settings"

    fun passwordDetail(id: Long) = "password_detail/$id"
    fun passwordEdit(id: Long = -1L, folderId: Long? = null) =
        "password_edit?id=$id&folderId=${folderId ?: -1L}"
    fun noteDetail(id: Long) = "note_detail/$id"
    fun noteEdit(id: Long = -1L, folderId: Long? = null) =
        "note_edit?id=$id&folderId=${folderId ?: -1L}"
}

@Composable
fun ShieldNavGraph(
    navController: NavHostController,
    modifier: Modifier = Modifier
) {
    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        modifier = modifier
    ) {
        composable(Routes.HOME) { HomeScreen(navController) }

        composable(Routes.PASSWORD_LIST) { PasswordListScreen(navController) }
        composable(
            route = Routes.PASSWORD_DETAIL,
            arguments = listOf(navArgument("id") { type = NavType.LongType })
        ) { backStackEntry ->
            val id = backStackEntry.arguments?.getLong("id") ?: -1L
            PasswordDetailScreen(navController = navController, passwordId = id)
        }
        composable(
            route = Routes.PASSWORD_EDIT,
            arguments = listOf(
                navArgument("id") {
                    type = NavType.LongType
                    defaultValue = -1L
                },
                navArgument("folderId") {
                    type = NavType.LongType
                    defaultValue = -1L
                }
            )
        ) { backStackEntry ->
            val id = backStackEntry.arguments?.getLong("id") ?: -1L
            val folderId = backStackEntry.arguments?.getLong("folderId")?.takeIf { it > 0L }
            PasswordEditScreen(navController = navController, passwordId = id, initialFolderId = folderId)
        }

        composable(Routes.NOTE_LIST) { NoteListScreen(navController) }
        composable(
            route = Routes.NOTE_DETAIL,
            arguments = listOf(navArgument("id") { type = NavType.LongType })
        ) { backStackEntry ->
            val id = backStackEntry.arguments?.getLong("id") ?: -1L
            NoteDetailScreen(navController = navController, noteId = id)
        }
        composable(
            route = Routes.NOTE_EDIT,
            arguments = listOf(
                navArgument("id") {
                    type = NavType.LongType
                    defaultValue = -1L
                },
                navArgument("folderId") {
                    type = NavType.LongType
                    defaultValue = -1L
                }
            )
        ) { backStackEntry ->
            val id = backStackEntry.arguments?.getLong("id") ?: -1L
            val folderId = backStackEntry.arguments?.getLong("folderId")?.takeIf { it > 0L }
            NoteEditScreen(navController = navController, noteId = id, initialFolderId = folderId)
        }

        composable(Routes.MONITOR) { MonitorScreen(navController) }
        composable(Routes.ID_PHOTO) { IdPhotoScreen(navController) }
        composable(Routes.FILE_CONVERT) { FileConvertScreen(navController) }
        composable(Routes.PHOTO_CLEAN) { PhotoCleanScreen(navController) }
        composable(Routes.VAULT) { VaultScreen(navController) }
        composable(Routes.SETTINGS) { SettingsScreen(navController) }
    }
}

package io.github.geonhee15.audedit

import android.app.Application
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.geonhee15.audedit.data.ProjectRepository
import io.github.geonhee15.audedit.model.Project
import io.github.geonhee15.audedit.ui.editor.EditorController
import io.github.geonhee15.audedit.ui.editor.EditorScreen
import io.github.geonhee15.audedit.ui.home.HomeScreen
import io.github.geonhee15.audedit.ui.theme.AudEditTheme
import io.github.geonhee15.audedit.ui.theme.Palette

class AppViewModel(private val app: Application) : AndroidViewModel(app) {
    private val repo = ProjectRepository(app)

    var projects by mutableStateOf(repo.list())
        private set
    var editor by mutableStateOf<EditorController?>(null)
        private set

    private fun refresh() {
        projects = repo.list()
    }

    fun create(name: String) {
        open(repo.create(name))
    }

    fun open(project: Project) {
        val fresh = repo.load(project.id) ?: return
        editor?.close()
        editor = EditorController(app, repo, fresh, viewModelScope)
    }

    fun closeEditor() {
        editor?.close()
        editor = null
        refresh()
    }

    fun rename(project: Project, name: String) {
        repo.rename(project.id, name)
        refresh()
    }

    fun duplicate(project: Project) {
        repo.duplicate(project.id, "${project.name} 복사본")
        refresh()
    }

    fun delete(project: Project) {
        repo.delete(project.id)
        refresh()
    }

    /** Stops sound when the app goes to the background. */
    fun onBackground() {
        editor?.pause()
    }

    override fun onCleared() {
        editor?.close()
    }
}

class MainActivity : ComponentActivity() {
    private var model: AppViewModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // The app is always dark, so ask for light system-bar icons whatever the system theme.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            AudEditTheme {
                val vm: AppViewModel = viewModel()
                model = vm
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Palette.Background)
                ) {
                    AnimatedContent(
                        targetState = vm.editor,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "screen",
                    ) { editor ->
                        if (editor == null) {
                            HomeScreen(vm)
                        } else {
                            EditorScreen(editor, onBack = vm::closeEditor)
                        }
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        model?.onBackground()
    }
}

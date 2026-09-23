package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.platform.HomeSort
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.ScopeSortRow
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.HomeUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Evidence for #167, not assertions: Home's scope/sort row with the sort menu open, light and dark.
 * [HomeSortMenuTest] is what holds the rules.
 */
@RunWith(AndroidJUnit4::class)
class HomeSortShotsTest {
    @get:Rule
    val compose = createComposeRule()

    /** The menu open over the row that opened it, with `Number` taken — one of the two sorts this PR adds. */
    @Test
    fun the_sort_menu_renders_in_both_themes() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                        ScopeSortRow(
                            state = HomeUiState(sort = HomeSort.NUMBER),
                            onScope = {},
                            onSort = {},
                            onLayout = {},
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag(Tags.HOME_SORT).performClick()
        save("android-home-sort-menu-light")
        compose.runOnIdle { dark.value = true }
        save("android-home-sort-menu-dark")
    }

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

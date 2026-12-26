package com.playertwo.controlegithub

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AppIconsTest {
    @Test
    fun iconsHaveStandardMaterialDimensionsAndPaths() {
        val icons =
            listOf(
                "Outlined.Book" to AppIcons.Book,
                "Outlined.Code" to AppIcons.Code,
                "Outlined.Description" to AppIcons.Description,
                "Outlined.FilterList" to AppIcons.FilterList,
                "Outlined.Folder" to AppIcons.Folder,
                "Outlined.StarBorder" to AppIcons.StarBorder,
                "Outlined.ContentCopy" to AppIcons.ContentCopy,
                "Outlined.Link" to AppIcons.Link,
                "Outlined.OpenInNew" to AppIcons.OpenInNew,
            )

        icons.forEach { (expectedName, icon) ->
            assertEquals(expectedName, icon.name)
            assertEquals(24.dp, icon.defaultWidth)
            assertEquals(24.dp, icon.defaultHeight)
            assertEquals(24f, icon.viewportWidth)
            assertEquals(24f, icon.viewportHeight)
            assertTrue("Expected vector path nodes for $expectedName", icon.root.size > 0)
        }
    }

    @Test
    fun iconsReturnCachedInstances() {
        assertSame(AppIcons.Book, AppIcons.Book)
        assertSame(AppIcons.Code, AppIcons.Code)
        assertSame(AppIcons.Description, AppIcons.Description)
        assertSame(AppIcons.FilterList, AppIcons.FilterList)
        assertSame(AppIcons.Folder, AppIcons.Folder)
        assertSame(AppIcons.StarBorder, AppIcons.StarBorder)
        assertSame(AppIcons.ContentCopy, AppIcons.ContentCopy)
        assertSame(AppIcons.Link, AppIcons.Link)
        assertSame(AppIcons.OpenInNew, AppIcons.OpenInNew)
    }
}

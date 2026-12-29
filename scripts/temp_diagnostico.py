"""TEMPORÁRIO: registra a tela no momento da falha dos testes instáveis."""
from pathlib import Path
import re
base = Path('app/src/androidTest/java/com/playertwo/controlegithub')
regra = '''

    @get:Rule(order = 1)
    val diagnostico =
        object : org.junit.rules.TestWatcher() {
            override fun failed(e: Throwable, description: org.junit.runner.Description) {
                val ime = runCatching {
                    androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
                        .executeShellCommand("dumpsys input_method").let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it) }
                        .bufferedReader().readLines().filter { it.contains("mInputShown") || it.contains("mImeWindowVis") }
                }.getOrNull()
                android.util.Log.e("FLK", "#### ${description.methodName} ime=$ime erro=${e.message?.take(300)}")
                runCatching { compose.onAllNodes(androidx.compose.ui.test.isRoot()).printToString(maxDepth = 40) }
                    .getOrElse { it.toString() }.lines()
                    .filter { l -> listOf("Bounds", "Tag:", "Node #", "Text =", "EditableText", "Disabled", "IsDialog").any(l::contains) }
                    .forEach { android.util.Log.e("FLK", it.take(260)) }
            }
        }
'''
for nome in ['EditAndCommentIssueUiTest', 'WorkListSearchFilterUiTest', 'NavigationStateAndSafeguardsUiTest', 'GitHubActionsRunControlsUiTest', 'CommentActionsAndReactionsUiTest', 'GitHubRepositoryDetailScreenTest', 'GitHubActionsScreenTest']:
    p = base / f'{nome}.kt'
    s = p.read_text()
    m = re.search(r'val compose = create\w+(<\w+>)?\(\)', s)
    s = s[:m.end()] + regra + s[m.end():]
    s = s.replace('\nimport ', '\nimport androidx.compose.ui.test.printToString\nimport ', 1)
    p.write_text(s)

p = base / 'CommentActionsAndReactionsUiTest.kt'
s = p.read_text()
alvo = '            // Confirming discard closes both the dialog and the edit sheet.\n'
assert s.count(alvo) == 1
p.write_text(s.replace(alvo, alvo + '''            repeat(2) { vez ->
                val foco = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
                    .executeShellCommand("dumpsys window").let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it) }
                    .bufferedReader().readLines().filter { it.contains("mCurrentFocus") || it.contains("mFocusedApp") }
                android.util.Log.e("FOCO", "vez=$vez $foco")
                if (vez == 0) android.os.SystemClock.sleep(3_000)
            }
'''))

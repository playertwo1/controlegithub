#!/usr/bin/env bash
# TEMPORÁRIO: repete os testes instáveis por 14 minutos e resume.
P=com.playertwo.controlegithub
adb shell settings put global hide_error_dialogs 1
adb install -r app/build/outputs/apk/debug/app-debug.apk >/dev/null
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >/dev/null
ALVO=$(adb shell pm list instrumentation | tr -d '\r' | sed -n "s/instrumentation:\(.*\) (target.*/\1/p" | grep "$P" | head -1)
E=$P.EditAndCommentIssueUiTest; A=$P.GitHubActionsRunControlsUiTest; N=$P.NavigationStateAndSafeguardsUiTest; C=$P.CommentActionsAndReactionsUiTest
L="$E#commentSuccessSubmitsPostAppendsToUiAndClearsInput,$E#editIssueFailurePreservesDraftAndDisplaysError,$E#commentFailurePreservesDraftTextAndDisplaysError,$E#commentAntiDoubleTapDisablesButtonDuringSubmission,$A#activeWorkflowDispatchesOnSelectedBranchAndRefreshesRuns,$A#workflowDispatchSupportsCustomRefAndTypedInputsValidation,$P.WorkListSearchFilterUiTest#issuesScreenSearchesFiltersAndResetsEmptyState,$N#clearRecentHistoryOnHomeRequiresConfirmation,$N#markdownExternalLinkDialogSurvivesStateRestoration,$P.GitHubActionsScreenTest#pendingCancelDialogAndFeedbackBannerSurviveStateRestoration,$C#commentEditSheetDismissGuardsUnsavedChangesAndClosesImmediatelyWhenUnchanged,$C#commentActionsPreservesEditSheetInputAndErrorsAcrossStateRestoration,$P.GitHubRepositoryDetailScreenTest#creatingIssueFromRepositoryWorkScreenPreservesTabFilterRefreshesAndOpensCreatedIssue"
L="$L,$E#editIssueSuccessSubmitsPatchAndUpdatesHeader,$E#mutationGuardEmptyValidation,$E#editIssueCancelPromptsWhenDirtyDeletesDraftAndCleanExitSkipsDialog,$P.CreatePullRequestCommentUiTest,$P.CreateIssueUiTest,$C#overflowMenuIsAuthorGatedAndEditUpdatesComment,$P.NavigationTest#creatingIssueFromRepositoryWorkPushesRouteAndRefreshesOnSubmit,$P.PullRequestMergeAndDiffUiTest#commentAndReviewControlsDisabledWhilePrMutationIsInFlight,$P.IssueMetadataAndStateUiTest#mutationGuardAntiDoubleTapDisablesButtonDuringStateChange,$P.SubmitPullRequestReviewUiTest"
fim=$((SECONDS + 840)); n=0; : > saida.txt
while [ $SECONDS -lt $fim ]; do
  n=$((n + 1)); adb logcat -c
  adb shell am instrument -w -r -e class "$L" "$ALVO" | tr -d '\r' > r.txt
  adb logcat -d -s FOCO:E | grep vez= | cut -c1-300
  if grep -qE "STATUS_CODE: -[12]|Process crashed" r.txt; then
    echo "== RODADA $n"; grep -E "INSTRUMENTATION_STATUS: (test|stack)=|STATUS_CODE: -[12]|Process crashed|^\s+at com\.playertwo" r.txt | grep -B1 -A3 -E "stack=|crashed" | cut -c1-260
    [ "$(grep -c '^== D' saida.txt)" -lt 14 ] && { echo "== D" >> saida.txt; adb logcat -d -s FLK:E AndroidRuntime:E | cut -c1-300 | head -400; }
    grep -B12 "STATUS_CODE: -2" r.txt | sed -n 's/.*STATUS: test=/FALHA /p' >> saida.txt
    grep "Process crashed" r.txt >> saida.txt
  fi
done
echo "RESUMO rodadas=$n ok=$(tail -3 r.txt | tr "\n" " ")"; grep -v '^== D' saida.txt | sort | uniq -c

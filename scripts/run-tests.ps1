$ErrorActionPreference = 'Stop'

$javaHome = 'C:\Program Files\Java\jdk-17'
if (-not (Test-Path $javaHome)) {
    throw 'JDK 17 was not found at C:\Program Files\Java\jdk-17'
}
$env:JAVA_HOME = $javaHome

& .\gradlew.bat :app:clean :app:compileDebugUnitTestJavaWithJavac
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

$classpath = @(
    'app\build\intermediates\javac\debug\compileDebugJavaWithJavac\classes',
    'app\build\intermediates\javac\debugUnitTest\compileDebugUnitTestJavaWithJavac\classes',
    (Join-Path $env:USERPROFILE '.gradle\caches\modules-2\files-2.1\junit\junit\4.13.2\8ac9e16d933b6fb43bc7f576336b8f4d7eb5ba12\junit-4.13.2.jar'),
    (Join-Path $env:USERPROFILE '.gradle\caches\modules-2\files-2.1\org.hamcrest\hamcrest-core\1.3\42a25dc3219429f0e5d060061f71acb49bf010a0\hamcrest-core-1.3.jar')
) -join ';'

& (Join-Path $javaHome 'bin\java.exe') -cp $classpath org.junit.runner.JUnitCore `
    com.defense.assistant.AnswerEpochTest `
    com.defense.assistant.AnswerDraftTest `
    com.defense.assistant.TextEvidenceTest `
    com.defense.assistant.ModelEndpointTest `
    com.defense.assistant.TranscriptParserTest `
    com.defense.assistant.TranscriptMergerTest `
    com.defense.assistant.AnswerContextInvariantTest `
    com.defense.assistant.DocxTextExtractorTest
exit $LASTEXITCODE

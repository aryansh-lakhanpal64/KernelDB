@echo off
setlocal
cd /d "%~dp0"
echo ===============================================
echo KernelDB Phase III - Core Regression Checks
echo ===============================================
where javac >nul 2>nul
if errorlevel 1 (
  echo ERROR: javac was not found. Install JDK 21 and set JAVA_HOME/PATH.
  pause
  exit /b 1
)
if not exist "build\core-checks" mkdir "build\core-checks"
javac -encoding UTF-8 -d "build\core-checks" ^
  "src\main\java\com\kerneldb\model\Course.java" ^
  "src\main\java\com\kerneldb\model\DatabaseState.java" ^
  "src\main\java\com\kerneldb\model\Enrollment.java" ^
  "src\main\java\com\kerneldb\model\JoinedEnrollment.java" ^
  "src\main\java\com\kerneldb\model\Student.java" ^
  "src\main\java\com\kerneldb\core\TransactionResult.java" ^
  "src\main\java\com\kerneldb\storage\PageBufferManager.java" ^
  "src\main\java\com\kerneldb\storage\StorageManager.java" ^
  "src\main\java\com\kerneldb\core\KernelDatabase.java" ^
  "src\main\java\com\kerneldb\concurrency\FairnessExperiment.java" ^
  "src\main\java\com\kerneldb\concurrency\DeadlockLab.java" ^
  "src\main\java\com\kerneldb\algorithms\PageReplacementSimulator.java" ^
  "src\main\java\com\kerneldb\algorithms\IndexComparisonSimulator.java" ^
  "src\test\java\com\kerneldb\Phase3CoreRegressionTest.java" ^
  "src\test\java\com\kerneldb\Phase3AlgorithmDeadlockTest.java"
if errorlevel 1 (
  echo ERROR: Core test compilation failed.
  pause
  exit /b 1
)
java -cp "build\core-checks" com.kerneldb.Phase3CoreRegressionTest
if errorlevel 1 (
  echo ERROR: One or more core regression checks failed.
  pause
  exit /b 1
)
java -cp "build\core-checks" com.kerneldb.Phase3AlgorithmDeadlockTest
if errorlevel 1 (
  echo ERROR: Algorithm/deadlock lab checks failed.
  pause
  exit /b 1
)
echo.
echo Core regression checks passed. The JavaFX GUI is checked separately with RUN_PROJECT.bat.
pause
endlocal

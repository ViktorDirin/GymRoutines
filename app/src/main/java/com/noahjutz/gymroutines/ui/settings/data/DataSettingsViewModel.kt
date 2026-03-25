package com.noahjutz.gymroutines.ui.settings.data

import android.app.Application
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jakewharton.processphoenix.ProcessPhoenix
import com.noahjutz.gymroutines.data.AppDatabase
import com.noahjutz.gymroutines.data.AppPrefs
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

class DataSettingsViewModel(
    private val preferences: DataStore<Preferences>,
    private val database: AppDatabase,
    private val application: Application,
) : ViewModel() {
    val isWorkoutInProgress =
        preferences.data.map { preferences ->
            val currentWorkoutId = preferences[AppPrefs.CurrentWorkout.key]
            currentWorkoutId != null && currentWorkoutId >= 0
        }

    fun exportDatabase(uri: Uri) {
        database.close()
        val inStream =
            application.applicationContext
                .getDatabasePath("workout_routines_database")
                .inputStream()

        val outStream =
            application.applicationContext
                .contentResolver
                .openOutputStream(uri)

        inStream.use { input ->
            outStream?.use { output ->
                input.copyTo(output)
            }
        }
    }

    fun importDatabase(uri: Uri) {
        database.close()
        val inStream =
            application.applicationContext
                .contentResolver
                .openInputStream(uri)

        val databasePath =
            application.applicationContext
                .getDatabasePath("workout_routines_database")

        val outStream = databasePath.outputStream()

        inStream.use { input ->
            outStream.use { output ->
                input?.copyTo(output)
            }
        }
    }

    fun restartApp() = ProcessPhoenix.triggerRebirth(application.applicationContext)

    fun getCurrentTimeIso(): String {
        val now = Calendar.getInstance().time
        val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault())
        return formatter.format(now)
    }

    fun finishWorkout() {
        viewModelScope.launch {
            preferences.edit { it[AppPrefs.CurrentWorkout.key] = -1 }
        }
    }

    /** Returns a timestamped filename, e.g. GymExport_20260325_2153.csv */
    fun generateCsvFileName(): String {
        val formatter = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).apply {
            timeZone = TimeZone.getDefault()
        }
        return "GymExport_${formatter.format(Date())}.csv"
    }

    /**
     * Builds and returns the full CSV content string.
     * Date column:       yyyy-MM-dd (local time)
     * Start/End Time:    HH:mm (local 24h, no seconds)
     * Set Time column:   mm:ss duration from WorkoutSet.time (seconds), empty if null or 0
     */
    suspend fun generateCsvContent(): String {
        val dateFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).apply {
            timeZone = TimeZone.getDefault()
        }
        val timeFormatter = SimpleDateFormat("HH:mm", Locale.getDefault()).apply {
            timeZone = TimeZone.getDefault()
        }

        val workouts = database.workoutDao.getWorkouts().first()
        val sb = StringBuilder()
        sb.appendLine("Date,Routine,Start Time,End Time,Set Time,Exercise,Set,Reps,Weight (kg)")

        for (workout in workouts) {
            val date = dateFormatter.format(workout.startTime)
            val startTime = timeFormatter.format(workout.startTime)
            val endTime = timeFormatter.format(workout.endTime)

            val routine = database.routineDao.getRoutineOld(workout.routineId)
            val routineName = (routine?.name ?: "Unknown Routine").escapeCsv()

            val workoutWithSets = database.workoutDao.getWorkoutWithSetGroups(workout.workoutId)
            if (workoutWithSets != null) {
                // Sort set groups by position to preserve training order
                val sortedGroups = workoutWithSets.setGroups.sortedBy { it.group.position }

                for (setGroupWithSets in sortedGroups) {
                    val exercise = database.exerciseDao.getExercise(setGroupWithSets.group.exerciseId)
                    val exerciseName = (exercise?.name ?: "Unknown Exercise").escapeCsv()
                    // Sort sets by primary key as insertion-order proxy
                    val sortedSets = setGroupWithSets.sets.sortedBy { it.workoutSetId }

                    for ((index, set) in sortedSets.withIndex()) {
                        val reps = set.reps?.toString() ?: ""
                        val weight = set.weight?.toString() ?: ""
                        // WorkoutSet.time is a user-logged exercise duration in seconds
                        val setTime = set.time
                            ?.takeIf { it > 0 }
                            ?.let { secs -> "%02d:%02d".format(secs / 60, secs % 60) }
                            ?: ""
                        sb.appendLine("$date,$routineName,$startTime,$endTime,$setTime,$exerciseName,${index + 1},$reps,$weight")
                    }
                }
            }
        }
        return sb.toString()
    }

    /** Writes [csvContent] to the URI returned by the system file picker. */
    fun writeCsvToUri(uri: Uri, csvContent: String) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    application.contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.write(csvContent.toByteArray(Charsets.UTF_8))
                    } ?: throw Exception("Failed to open output stream")
                }
                Toast.makeText(
                    application.applicationContext,
                    "Export saved successfully.",
                    Toast.LENGTH_LONG
                ).show()
            } catch (e: Exception) {
                Toast.makeText(
                    application.applicationContext,
                    "Error saving export: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
                Log.e("ExportWorkouts", "Error writing CSV to URI", e)
            }
        }
    }

    private fun String.escapeCsv(): String =
        if (contains(',') || contains('"') || contains('\n')) "\"${replace("\"", "\"\"")}\"" else this
}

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
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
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

    fun exportWorkoutsToTextFile() {
        viewModelScope.launch {
            try {
                val workoutsFlow = database.workoutDao.getWorkouts()
                val workouts = workoutsFlow.first()
                val sb = java.lang.StringBuilder()
                sb.appendLine("=== EXPORTED WORKOUTS ===")
                for (workout in workouts) {
                    sb.appendLine("Workout Date: ${workout.startTime}")
                    
                    val workoutWithSets = database.workoutDao.getWorkoutWithSetGroups(workout.workoutId)
                    if (workoutWithSets != null) {
                        for (setGroupWithSets in workoutWithSets.setGroups) {
                            val exerciseId = setGroupWithSets.group.exerciseId
                            val exercise = database.exerciseDao.getExercise(exerciseId)
                            val exerciseName = exercise?.name ?: "Unknown Exercise"
                            sb.appendLine("  Exercise: $exerciseName")
                            
                            for ((index, set) in setGroupWithSets.sets.withIndex()) {
                                val weight = set.weight
                                val reps = set.reps
                                val weightStr = if (weight != null) "${weight}kg" else "-"
                                val repsStr = if (reps != null) "$reps reps" else "-"
                                sb.appendLine("    Set ${index + 1}: $weightStr x $repsStr")
                            }
                        }
                    }
                    sb.appendLine("-------------------------")
                }
                
                withContext(Dispatchers.IO) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val resolver = application.contentResolver
                        val contentValues = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, "GymRoutines_Export.txt")
                            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS)
                        }
                        
                        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        val uri = resolver.insert(collection, contentValues)
                            ?: throw Exception("Failed to create MediaStore entry")
                            
                        resolver.openOutputStream(uri)?.use { outputStream ->
                            outputStream.write(sb.toString().toByteArray())
                        } ?: throw Exception("Failed to open output stream")
                    } else {
                        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                        if (!dir.exists() && !dir.mkdirs()) {
                            throw Exception("Failed to create Documents directory")
                        }
                        val file = java.io.File(dir, "GymRoutines_Export.txt")
                        file.writeText(sb.toString())
                    }
                }
                
                Toast.makeText(application.applicationContext, "Exported to Documents/GymRoutines_Export.txt", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(application.applicationContext, "Error exporting: ${e.message}", Toast.LENGTH_LONG).show()
                Log.e("ExportWorkouts", "Error exporting workouts", e)
            }
        }
    }
}

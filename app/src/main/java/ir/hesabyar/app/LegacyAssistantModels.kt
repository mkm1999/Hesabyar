package ir.hesabyar.app

import android.content.Context
import java.io.File

internal fun removeRetiredAssistantModels(context: Context) {
    val directory = File(context.noBackupFilesDir, "assistant-models")
    if (!directory.exists() || directory.deleteRecursively())
        context.deleteSharedPreferences("assistant_models")
}

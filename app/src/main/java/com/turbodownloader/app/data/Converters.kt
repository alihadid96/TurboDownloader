package com.turbodownloader.app.data

import androidx.room.TypeConverter

class Converters {
    @TypeConverter fun statusToString(v: DownloadStatus): String = v.name
    @TypeConverter fun stringToStatus(v: String): DownloadStatus = DownloadStatus.valueOf(v)
    @TypeConverter fun categoryToString(v: FileCategory): String = v.name
    @TypeConverter fun stringToCategory(v: String): FileCategory = FileCategory.valueOf(v)
    @TypeConverter fun kindToString(v: JobKind): String = v.name
    @TypeConverter fun stringToKind(v: String): JobKind = JobKind.valueOf(v)
}

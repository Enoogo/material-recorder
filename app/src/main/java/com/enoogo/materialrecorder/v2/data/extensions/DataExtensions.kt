package com.enoogo.materialrecorder.v2.data.extensions

import android.content.ContentResolver
import android.net.Uri
import com.enoogo.materialrecorder.v2.data.isContentPath
import com.enoogo.materialrecorder.v2.data.model.Record
import com.enoogo.materialrecorder.v2.data.model.SortOrder

const val RECORDS_COLUMN_ADDED = "added"
const val RECORDS_COLUMN_NAME = "name"
const val RECORDS_COLUMN_DURATION = "duration"

fun SortOrder.toSqlSortOrder(): String {
    return when (this) {
        SortOrder.DateDesc,
        SortOrder.NameDesc,
        SortOrder.DurationLongest -> "DESC"
        SortOrder.DateAsc,
        SortOrder.NameAsc,
        SortOrder.DurationShortest -> "ASC"
    }
}

fun SortOrder.toRecordsSortColumnName(): String {
    return when (this) {
        SortOrder.DateAsc,
        SortOrder.DateDesc -> RECORDS_COLUMN_ADDED
        SortOrder.NameAsc,
        SortOrder.NameDesc -> RECORDS_COLUMN_NAME
        SortOrder.DurationShortest,
        SortOrder.DurationLongest -> RECORDS_COLUMN_DURATION
    }
}

fun checkForLostRecords(records: List<Record>, resolver: ContentResolver? = null): List<Record> {
    return records.filter { it.isLostRecord(resolver) }
}

fun Record.isLostRecord(resolver: ContentResolver? = null): Boolean {
    if (!path.isContentPath()) return !isFileExists(path)
    return try {
        resolver?.openFileDescriptor(Uri.parse(path), "r")?.use { false } ?: true
    } catch (_: Exception) {
        true
    }
}
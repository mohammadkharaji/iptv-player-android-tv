package com.player.iptv.data.api

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.Strictness
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import com.player.iptv.data.model.EpisodeModel
import com.player.iptv.data.model.SeasonModel

object XtreamGson {
    val gson: Gson by lazy {
        GsonBuilder()
            .setStrictness(Strictness.LENIENT)
            .registerTypeAdapter(Int::class.javaPrimitiveType, LenientIntAdapter(allowNull = false))
            .registerTypeAdapter(Int::class.javaObjectType, LenientIntAdapter(allowNull = true))
            .registerTypeAdapter(Long::class.javaPrimitiveType, LenientLongAdapter(allowNull = false))
            .registerTypeAdapter(Long::class.javaObjectType, LenientLongAdapter(allowNull = true))
            .registerTypeAdapter(Double::class.javaPrimitiveType, LenientDoubleAdapter(allowNull = false))
            .registerTypeAdapter(Double::class.javaObjectType, LenientDoubleAdapter(allowNull = true))
            .create()
    }
}

class BackdropPathTypeAdapter : TypeAdapter<List<String>?>() {
    override fun write(
        out: JsonWriter,
        value: List<String>?,
    ) {
        if (value == null) {
            out.nullValue()
            return
        }
        out.beginArray()
        value.forEach { out.value(it) }
        out.endArray()
    }

    override fun read(reader: JsonReader): List<String> =
        when (reader.peek()) {
            JsonToken.NULL -> {
                reader.nextNull()
                emptyList()
            }
            JsonToken.BOOLEAN -> {
                reader.nextBoolean()
                emptyList()
            }
            JsonToken.STRING -> {
                val s = reader.nextString().trim()
                if (s.isEmpty()) emptyList() else listOf(s)
            }
            JsonToken.BEGIN_ARRAY -> {
                val result = mutableListOf<String>()
                reader.beginArray()
                while (reader.hasNext()) {
                    if (reader.peek() == JsonToken.STRING) {
                        val s = reader.nextString().trim()
                        if (s.isNotEmpty()) result.add(s)
                    } else {
                        reader.skipValue()
                    }
                }
                reader.endArray()
                result
            }
            else -> {
                reader.skipValue()
                emptyList()
            }
        }
}

class EpisodesMapTypeAdapter : TypeAdapter<Map<String, List<EpisodeModel>>?>() {
    private val episodeAdapter: TypeAdapter<EpisodeModel> by lazy {
        XtreamGson.gson.getAdapter(EpisodeModel::class.java)
    }

    override fun write(
        out: JsonWriter,
        value: Map<String, List<EpisodeModel>>?,
    ) {
        if (value == null) {
            out.nullValue()
            return
        }
        out.beginObject()
        for ((k, list) in value) {
            out.name(k)
            out.beginArray()
            for (ep in list) {
                episodeAdapter.write(out, ep)
            }
            out.endArray()
        }
        out.endObject()
    }

    override fun read(reader: JsonReader): Map<String, List<EpisodeModel>> =
        when (reader.peek()) {
            JsonToken.NULL -> {
                reader.nextNull()
                emptyMap()
            }
            JsonToken.BEGIN_OBJECT -> {
                val result = linkedMapOf<String, List<EpisodeModel>>()
                reader.beginObject()
                while (reader.hasNext()) {
                    val key = reader.nextName()
                    when (reader.peek()) {
                        JsonToken.BEGIN_ARRAY -> {
                            result[key] = readEpisodeArray(reader)
                        }
                        JsonToken.BEGIN_OBJECT -> {
                            val list = mutableListOf<EpisodeModel>()
                            reader.beginObject()
                            while (reader.hasNext()) {
                                reader.nextName()
                                if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                    episodeAdapter.read(reader)?.let { list.add(it) }
                                } else {
                                    reader.skipValue()
                                }
                            }
                            reader.endObject()
                            result[key] = list
                        }
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                result
            }
            JsonToken.BEGIN_ARRAY -> {
                val grouped = linkedMapOf<String, MutableList<EpisodeModel>>()
                reader.beginArray()
                var index = 0
                while (reader.hasNext()) {
                    when (reader.peek()) {
                        JsonToken.BEGIN_ARRAY -> {
                            val subList = readEpisodeArray(reader)
                            if (subList.isNotEmpty()) {
                                grouped[(index + 1).toString()] = subList.toMutableList()
                            }
                        }
                        JsonToken.BEGIN_OBJECT -> {
                            val ep = episodeAdapter.read(reader)
                            if (ep != null) {
                                grouped.getOrPut(ep.season.toString()) { mutableListOf() }.add(ep)
                            }
                        }
                        else -> reader.skipValue()
                    }
                    index++
                }
                reader.endArray()
                grouped
            }
            else -> {
                reader.skipValue()
                emptyMap()
            }
        }

    private fun readEpisodeArray(reader: JsonReader): List<EpisodeModel> {
        val list = mutableListOf<EpisodeModel>()
        reader.beginArray()
        while (reader.hasNext()) {
            if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                episodeAdapter.read(reader)?.let { list.add(it) }
            } else {
                reader.skipValue()
            }
        }
        reader.endArray()
        return list
    }
}

class SeasonsListTypeAdapter : TypeAdapter<List<SeasonModel>?>() {
    private val seasonAdapter: TypeAdapter<SeasonModel> by lazy {
        XtreamGson.gson.getAdapter(SeasonModel::class.java)
    }

    override fun write(
        out: JsonWriter,
        value: List<SeasonModel>?,
    ) {
        if (value == null) {
            out.nullValue()
            return
        }
        out.beginArray()
        for (season in value) {
            seasonAdapter.write(out, season)
        }
        out.endArray()
    }

    override fun read(reader: JsonReader): List<SeasonModel> =
        when (reader.peek()) {
            JsonToken.BEGIN_ARRAY -> {
                val list = mutableListOf<SeasonModel>()
                reader.beginArray()
                while (reader.hasNext()) {
                    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                        seasonAdapter.read(reader)?.let { list.add(it) }
                    } else {
                        reader.skipValue()
                    }
                }
                reader.endArray()
                list
            }
            JsonToken.NULL -> {
                reader.nextNull()
                emptyList()
            }
            else -> {
                reader.skipValue()
                emptyList()
            }
        }
}

private class LenientIntAdapter(
    private val allowNull: Boolean,
) : TypeAdapter<Int?>() {
    override fun write(
        out: JsonWriter,
        value: Int?,
    ) {
        if (value == null) out.nullValue() else out.value(value)
    }

    override fun read(reader: JsonReader): Int? {
        val fallback = if (allowNull) null else 0
        return when (reader.peek()) {
            JsonToken.NULL -> {
                reader.nextNull()
                fallback
            }
            JsonToken.BOOLEAN -> {
                reader.nextBoolean()
                fallback
            }
            JsonToken.NUMBER -> {
                val str = reader.nextString()
                str.toIntOrNull() ?: str.toDoubleOrNull()?.takeIf { it.isFinite() }?.toInt() ?: fallback
            }
            JsonToken.STRING -> {
                val str = reader.nextString().trim()
                if (str.isEmpty()) {
                    fallback
                } else {
                    str.toIntOrNull() ?: str.toDoubleOrNull()?.takeIf { it.isFinite() }?.toInt() ?: fallback
                }
            }
            else -> {
                reader.skipValue()
                fallback
            }
        }
    }
}

private class LenientLongAdapter(
    private val allowNull: Boolean,
) : TypeAdapter<Long?>() {
    override fun write(
        out: JsonWriter,
        value: Long?,
    ) {
        if (value == null) out.nullValue() else out.value(value)
    }

    override fun read(reader: JsonReader): Long? {
        val fallback = if (allowNull) null else 0L
        return when (reader.peek()) {
            JsonToken.NULL -> {
                reader.nextNull()
                fallback
            }
            JsonToken.BOOLEAN -> {
                reader.nextBoolean()
                fallback
            }
            JsonToken.NUMBER -> {
                val str = reader.nextString()
                str.toLongOrNull() ?: str.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong() ?: fallback
            }
            JsonToken.STRING -> {
                val str = reader.nextString().trim()
                if (str.isEmpty()) {
                    fallback
                } else {
                    str.toLongOrNull() ?: str.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong() ?: fallback
                }
            }
            else -> {
                reader.skipValue()
                fallback
            }
        }
    }
}

private class LenientDoubleAdapter(
    private val allowNull: Boolean,
) : TypeAdapter<Double?>() {
    override fun write(
        out: JsonWriter,
        value: Double?,
    ) {
        if (value == null) out.nullValue() else out.value(value)
    }

    override fun read(reader: JsonReader): Double? {
        val fallback = if (allowNull) null else 0.0
        return when (reader.peek()) {
            JsonToken.NULL -> {
                reader.nextNull()
                fallback
            }
            JsonToken.BOOLEAN -> {
                reader.nextBoolean()
                fallback
            }
            JsonToken.NUMBER -> {
                reader.nextString().toDoubleOrNull()?.takeIf { it.isFinite() } ?: fallback
            }
            JsonToken.STRING -> {
                val str = reader.nextString().trim().replace(',', '.')
                if (str.isEmpty()) fallback else (str.toDoubleOrNull()?.takeIf { it.isFinite() } ?: fallback)
            }
            else -> {
                reader.skipValue()
                fallback
            }
        }
    }
}

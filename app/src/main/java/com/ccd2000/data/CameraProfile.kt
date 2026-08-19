package com.ccd2000.data

import kotlinx.serialization.Serializable

@Serializable
data class CameraProfile(
    val id: String,
    val name: String,
    val shortName: String = name,
    val releaseYear: Int,
    val lutTexturePath: String,
    val params: ShaderParams = ShaderParams(),
    val timeStamp: TimeStampConfig = TimeStampConfig(),
)

@Serializable
data class ShaderParams(
    val saturation: Float = 1.0f,
    val contrast: Float = 1.0f,
    val bloomIntensity: Float = 0.0f,
    val bloomThreshold: Float = 0.8f,
    val noiseIntensity: Float = 0.0f,
    val sharpenAmount: Float = 0.0f,
)

@Serializable
data class TimeStampConfig(
    val enabled: Boolean = true,
    val colorHex: String = "#FF9900",
    val format: String = "yyyy.MM.dd",
)

package com.ccd2000.gl

object Shaders {

    const val VERTEX = """
#version 300 es
layout(location = 0) in vec4 aPosition;
layout(location = 1) in vec4 aTexCoord;
uniform mat4 uTexMatrix;
out vec2 vTexCoord;
void main() {
    gl_Position = aPosition;
    vTexCoord = (uTexMatrix * aTexCoord).xy;
}
"""

    // 相机预览:CameraX 输出的是外部纹理,必须 samplerExternalOES
    private const val HEADER_OES = """
#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
uniform samplerExternalOES uImageTexture;
"""

    // 拍照离屏渲染:输入是普通 2D 纹理
    private const val HEADER_2D = """
#version 300 es
precision mediump float;
uniform sampler2D uImageTexture;
"""

    // 共享色彩管线:锐化 -> 64^3 LUT -> 对比/饱和 -> 高光激励 -> 动态噪点
    private const val BODY = """
in vec2 vTexCoord;
out vec4 fragColor;

uniform sampler2D uLutTexture;
uniform float uSaturation;
uniform float uContrast;
uniform float uBloomIntensity;
uniform float uBloomThreshold;
uniform float uNoiseIntensity;
uniform float uSharpenAmount;
uniform float uNoiseSeed;
uniform vec2 uTexelSize;

// 512x512 贴图 = 8x8 平铺的 64x64 小块 => 64^3 3D LUT
// 布局约定(与 tools/generate_luts.py 严格一致):
//   tile = (b % 8, b / 8), 块内 x = r, y = g(图像行向下对应 g 增大)
vec3 sampleLut(vec3 color) {
    float blue = color.b * 63.0;
    float b0 = floor(blue);
    float b1 = min(b0 + 1.0, 63.0);

    vec2 tile0 = vec2(mod(b0, 8.0), floor(b0 / 8.0));
    vec2 tile1 = vec2(mod(b1, 8.0), floor(b1 / 8.0));

    vec2 inner = color.rg * (0.125 - 1.0 / 512.0) + 0.5 / 512.0;

    vec3 c0 = texture(uLutTexture, tile0 * 0.125 + inner).rgb;
    vec3 c1 = texture(uLutTexture, tile1 * 0.125 + inner).rgb;
    return mix(c0, c1, blue - b0);
}

float rand(vec2 co) {
    return fract(sin(dot(co, vec2(12.9898, 78.233))) * 43758.5453);
}

void main() {
    vec3 color = texture(uImageTexture, vTexCoord).rgb;

    // 1. 廉价 USM 锐化(模拟早期 ISP 边缘增强)
    if (uSharpenAmount > 0.001) {
        vec3 blur = (texture(uImageTexture, vTexCoord + vec2(uTexelSize.x, 0.0)).rgb
                   + texture(uImageTexture, vTexCoord - vec2(uTexelSize.x, 0.0)).rgb
                   + texture(uImageTexture, vTexCoord + vec2(0.0, uTexelSize.y)).rgb
                   + texture(uImageTexture, vTexCoord - vec2(0.0, uTexelSize.y)).rgb) * 0.25;
        color = clamp(color + (color - blur) * uSharpenAmount, 0.0, 1.0);
    }

    // 2. LUT 基础色彩映射
    color = sampleLut(clamp(color, 0.0, 1.0));

    // 3. 对比度 / 饱和度
    color = clamp((color - 0.5) * uContrast + 0.5, 0.0, 1.0);
    float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));
    color = clamp(mix(vec3(luma), color, uSaturation), 0.0, 1.0);

    // 4. 高光激励(Bloom-lite,单 pass 近似;多 pass 高斯 Bloom 留作后续迭代)
    float hi = smoothstep(uBloomThreshold, 1.0, luma);
    color += color * hi * uBloomIntensity;

    // 5. 动态数码噪点(uNoiseSeed 每帧变化,主要作用于中暗部)
    float n = rand(vTexCoord * (713.0 + uNoiseSeed) + uNoiseSeed) - 0.5;
    float darkMask = 1.0 - smoothstep(0.0, 0.6, luma);
    color += vec3(n * uNoiseIntensity) * (0.3 + 0.7 * darkMask);

    fragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
}
"""

    val FRAGMENT_OES: String get() = HEADER_OES + BODY
    val FRAGMENT_2D: String get() = HEADER_2D + BODY
}

# CCD2000 — 复古 CCD 卡片相机

复刻 2000 年代早期数码卡片机(CCD 传感器)色彩与质感的 Android 相机应用。
Data-Driven 架构:相机特征 = 512x512 3D LUT PNG + JSON Shader 参数,实时渲染、即点即切。

## 技术栈

- Kotlin 2.0 + Jetpack Compose(无 Hilt,单屏应用手动装配)
- CameraX(Preview 自定义 SurfaceProvider + ImageCapture)
- OpenGL ES 3.0(GLSurfaceView,RENDERMODE_WHEN_DIRTY)
- 远端构建:rdev + mise(temurin-17),Gradle 8.9(腾讯镜像源)

## 渲染管线(GL 线程)

```
预览: CameraX -> SurfaceTexture(OES 外部纹理)
      -> [USM 锐化 -> 64³ LUT -> 对比/饱和 -> 高光激励 -> 动态噪点] -> 屏幕
拍照: ImageCapture JPEG -> Bitmap(2D 纹理)
      -> 同一管线 -> FBO -> glReadPixels -> 点阵时间戳 -> MediaStore
```

关键实现点(相对原设计文档的修正):

1. **相机帧是外部纹理**:必须用 `samplerExternalOES` + `GL_OES_EGL_image_external_essl3`,
   且采样坐标需乘 `SurfaceTexture.getTransformMatrix()`;拍照离屏路径用普通 `sampler2D`,
   两个 Fragment Shader 共享同一段色彩管线代码。
2. **取景方向**:UI 锁定竖屏;`Preview.targetRotation` 固定 `ROTATION_0`,
   物理朝向由 `OrientationEventListener` 量化为 0/90/180/270 后在渲染矩阵上叠加反向补偿
   (`-q`),横握/倒置时预览与用户视角一致;同时同步 `ImageCapture.targetRotation`,
   保证存盘照片方向正确。
3. **噪点必须含时间种子**(`uNoiseSeed` 每帧 +1),否则是静态脏点而非胶片颗粒。
4. **LUT 是 64³**(512x512 = 8x8 平铺 64x64 小块),布局与 `tools/generate_luts.py` 严格一致:
   `tile = (b%8, b/8)`,块内 x=r、行 y=g。生成器同时输出 identity LUT 用于验证管线。
5. Bloom 当前为单 pass 高光激励;多 pass(降采样+高斯+叠加)留作后续迭代。

## 机型 Profile(在线同步)

App 不内置任何相机,全部经网络同步:

- 数据源:仓库根 `profiles/`(`<id>/profile.json` + `<id>/lut.png` + `index.json`)
- 分发:jsDelivr `cdn.jsdelivr.net/gh/pingfury108/ccd2000@latest/profiles/`(按 tag 不可变缓存),
  兜底 `raw.githubusercontent.com/.../main/profiles/`
- App 启动静默同步:`index.json` 比 packVersion → 全量下载到 filesDir → sha256 校验 → 原子替换;
  失败时选择条处显示重试入口
- 新增/修改机型:改 `profiles/<id>/profile.json` 和 `tools/generate_luts.py` 里的变换函数,推送后
  GitHub Action(`.github/workflows/bake-profiles.yml`)自动烘 LUT、更新 index、打递增 tag(v0.x.y)

## 构建与真机调试(rdev)

```bash
rdev sync                                    # 同步到服务器
rdev mise x java@temurin-17 -- ./gradlew assembleDebug --no-daemon
rdev adb install -r app/build/outputs/apk/debug/app-debug.apk
rdev adb shell am start -n com.ccd2000/.MainActivity
```

- 服务器需配置 `local.properties`: `sdk.dir=/home/pfy/Android/Sdk`
- 手机通过 adb 连在构建服务器上;`adb devices` 确认后可直接 install/截图/logcat。

## 目录

```
app/src/main/java/com/ccd2000/
  MainActivity.kt          # 权限门控 + 装配
  camera/CameraController  # CameraX 绑定/闪光灯/前后摄/拍照
  gl/CcdRenderer           # GL 线程渲染器(预览 + 离屏拍照)
  gl/Shaders.kt            # OES/2D 双版本 Fragment Shader,共享色彩管线
  gl/GlUtil.kt             # Program/纹理工具
  data/                    # Profile 模型 + filesDir 加载
  sync/ProfileSyncManager  # jsDelivr 同步相机包(sha256 校验 + 原子替换)
  capture/PhotoSaver       # MediaStore 写入 DCIM/CCD2000
  ui/                      # Compose 拟物 UI + ViewModel + CameraHost 装配
profiles/                  # 相机包数据源(CI 烘 LUT + index.json)
tools/generate_luts.py     # LUT 生成器: uv run --with numpy --with pillow tools/generate_luts.py
```

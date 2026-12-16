# create_aerosim 1.0.0-beta

Create: Aeronautics 的外形气动附属模组。支持机身和动态翼面气动、螺旋桨变桨、蒙皮和飞行 HUD。

## 安装和升级

使用 Minecraft 1.21.1、Java 21、NeoForge 21.1.264、Create 6.0.10 和 Sable 2.0.6。整合包搭配 Create: Aeronautics 1.3.2，Create Flight Control 0.8.3 为可选联动。客户端和服务端都应把旧版模组 JAR 换成 `create_aerosim-1.0.0-beta.jar`。联机继续使用协议 57。依赖由玩家或整合包单独安装。

模组 ID 和资源命名空间沿用 `aerodynamics`，可保留原存档和配置。现有默认参考密度为 0.1，蒙皮面片预算为 1000，通用阻力补偿默认启用。旧调试项已退出运行路径。

## 对应源码和构建

下载同一发布条目的 `create_aerosim-1.0.0-beta-sources.zip` 并解压。从源码根目录用 Python 3.11+ 与 Java 21 运行 `python verify.py`。将 `JAVA_HOME` 指向 JDK，将 `AEROSIM_COMPILE_LIBS` 指向锁定的 NeoForge 1.21.1 开发类路径目录，包含已映射的 Minecraft 开发依赖和对应版本的 Create、Sable 等库。文件名与 SHA-256 见 `COMPILE-CLASSPATH.sha256`。工作区已有这套离线依赖时，直接运行 `python project/aerodynamics-0600/verify.py`。构建只使用本次的源码和资源。

音效源脚本位于 `audio-source/build_release_audio.py`。校验或重生成 Ogg 需要 NumPy 2.3.5 和带 libvorbis 的 FFmpeg，通过 `--ffmpeg` 指定可执行文件。常规 JAR 构建直接打包当前 Ogg。

## 验收

用户已确认 0.6.4.2 及此前的 Minecraft 1.21.1 实机验收通过。离线验证覆盖控制器资源和六向姿态、斜叶片拟合、规划工具界面布局、三角尺两档发光、联机协议、混音逻辑、迁移及气动性能。1.21.1 实机复查包括规划工具的按钮间距、分页导航、物品栏和手持外观、绑定后的暗处发光、资源重载、静态蒙皮到动态蒙皮的装拆切换、斜叶片变桨，以及兼容模式切换。beta 新音源的听感和实际联机仍待复查。

当前公开接口提供只读船体状态和求解事件。主动飞控与自动驾驶、RCS 雷达反射面、动态转子路线 B 均在本版范围之外。转子反作用力矩沿用设定转速下的近似模型。

## 许可

模组元数据声明 `MPL-2.0 AND LicenseRef-ARR-Assets`。源码按 MPL-2.0 提供，模型、纹理、声音等游戏资源保留所有权利。见 `LICENSE`、`ASSETS-LICENSE` 和 `DEPENDENCIES.md`。

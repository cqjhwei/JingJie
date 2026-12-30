# 第三方组件

[正式构建依赖](../dependencies.lock)和[测试依赖](../tests/dependencies.lock)分别列出每个文件的 SHA-256 与原始下载地址。下载器核对每个文件摘要。第三方组件遵循各自上游许可。

| 项目 | 用途 |
| --- | --- |
| [libadb-android](https://github.com/MuntashirAkon/libadb-android) 3.1.1、[spake2-java](https://github.com/MuntashirAkon/spake2-java) 2.2.1、[sun-security-android](https://github.com/MuntashirAkon/sun-security-android) 1.1 | 本机无线调试配对、连接和本机证书 |
| [Bouncy Castle](https://www.bouncycastle.org/) 1.81、[Conscrypt](https://github.com/google/conscrypt) 2.5.3 | 标准安全组件 |
| [Shizuku API](https://github.com/RikkaApps/Shizuku-API) 13.1.5 | 读取可选服务状态 |
| [AndroidX Annotation](https://developer.android.com/jetpack/androidx/releases/annotation) 1.9.1、[Kotlin](https://github.com/JetBrains/kotlin) 2.0.21 | 注解及编译类型 |
| [Robolectric](https://github.com/robolectric/robolectric) 4.18.1、[JUnit](https://github.com/junit-team/junit4) 4.13.2 | 仅用于测试 |

原版系统广告清理思路参考 [android-ad-cleaner](https://github.com/rddmwmddr/android-ad-cleaner)。本项目延续净界 6.6 的本机操作与偏好数据格式。

[Apache License 2.0](Apache-2.0.txt) · [Bouncy Castle 许可](https://www.bouncycastle.org/about/license/)

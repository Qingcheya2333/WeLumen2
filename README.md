DX 微信美化模块（v1.0.5 GPL-3.0 开源版）

基于自研极简 Dot-Line UI（DL-UI v4.0）设计的微信美化模块，面向 LSPosed / libxposed API 102 与 Zygisk 环境，作用域为微信 `com.tencent.mm`。
设计系统仓库：https://github.com/FllByx/Dot-Line-UI

v1.0.5 更新要点
- 首页分类标签栏重构：Adapter 级实时紧凑重排（零空隙、支持微信 8.0.80 R8 混淆适配器）+ 120fps 随列表自然上滑收起至顶栏后方
- 朋友圈「左文右图」彻底修复：改用 R8 无关的 `ConstraintLayout` `onMeasure/onLayout` 精准重排钩子，完整适配单图（`MaskImageView` / `QImageView`）、多图、视频与纯文字零留白
- 首页小体积卡片修复：折叠置顶聊天卡稳定绘制、新增 `ListView` 头部视图守卫杜绝空白卡片与闪烁
- 双轨主题目录规范统一：V1 轻量主题包统一至 `/sdcard/Download/DX_1/`（支持系统文件管理器 SAF 选择与自动扫描）；V2 深度框架包统一至 `/sdcard/Download/DX_2/`（KSU WebUI 与 LSPosed 应用页均明示路径并严格仅扫 `DX_2` 目录）
- 双轨主题架构与 SDK v2：23 个标准图标 Key、10 个语义色板 Token、双外观气泡、受控红包色板、2 次启动失败自动熔断回滚
- KSU/Zygisk 共存检测修复：停用 LSPosed 模块或关闭注入时不再误报双模块共存；开屏动画统一为固定 20% 音量与强制线性马达震动（老用户不重播）
- 模块化代码拆分：GlobalBgFeature、DxPanelDialog、MomentsCardEngine、WeChatRealDataProvider、ChatroomInfoEngine、FriendProfileEngine 已按职责拆分

构建
需要 JDK 17、Android SDK 35。
运行单元测试：`./gradlew :dxcore:testDebugUnitTest`
构建调试包：`./gradlew :app:assembleDebug`
开源包 `applicationId` 为 `com.example.dx.opensource`，与正式版包名不同，不能覆盖安装正式版。
仓库不包含正式签名密钥、闭源保护壳及个人头像资源，自行构建请使用自己的签名。

开源协议
本项目以 GNU General Public License v3.0 开源，详见 LICENSE。第三方依赖遵循各自协议。

反馈
请通过 GitHub Issues 提交问题，并附上模块版本、微信版本、Android 版本和复现步骤。

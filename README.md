# Codex Remote Android (Native Compose)

原生 Android 客户端（Kotlin + Jetpack Compose），通过端到端加密直连 Codex Remote 网关与 Cockpit，原生内置按会话切号与用量查询（`accountBridge`）。

- 默认服务器：`https://115.159.41.122:8001`
- 键盘：原生 `adjustResize` + `imePadding`，由 Android 系统窗口直接处理软键盘。
- 鉴权：网关非浏览器客户端头 `x-codex-client: android-native` + `Authorization: Bearer <sid>`。
- 构建与签名：由 GitHub Actions 执行（`:app:testDebugUnitTest` + `:app:assembleRelease`），tag `v*` 自动发布 GitHub Release APK。

## 本地构建（可选）
```bash
./gradlew :app:testDebugUnitTest :app:assembleRelease
```
签名环境变量：`KEYSTORE_FILE`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`（未设置时使用 debug 签名）。

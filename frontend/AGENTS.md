# IoT-Lab 前端开发规范

本目录遵循仓库根目录的 [项目规范](../AGENTS.md)。使用 Vue 3、TypeScript、Vite、Element Plus 和 ECharts。以下命令均在 `frontend/` 下使用 pnpm 执行。

## 代码组织与风格

- `@` 指向 `src/`。页面放在 `views/`，布局放在 `layout/`，共享组件放在 `components/`，组合式函数放在 `composables/`，纯数据处理逻辑放在 `utils/`。
- 新文件使用小写或短横线命名，如 `device-detail.vue`、`use-telemetry.ts`。保留已有文件名。
- Vue 单文件组件按 `<template>`、`<script setup lang="ts">`、`<style scoped>` 排列。
- 脚本中显式导入 Vue、Vue Router、Pinia、Element Plus 的 API、图标及业务依赖。纯类型使用 `import type` 或行内 `type`。
- TypeScript 开启严格检查。回调缺少类型推断时优先使用依赖库提供的类型。避免显式 `any`，不使用 `@ts-ignore` 掩盖错误。
- 模板中的 Element Plus 组件由 `unplugin-vue-components` 按需自动解析，主题由 `src/main.ts` 统一加载。不要手改插件生成的 `src/components.d.ts`。

## 路由与数据访问

- 在 `src/router/index.ts` 的布局路由下注册页面。设置 `meta.title`，菜单入口配置 `meta.icon`，详情页省略图标并用 `meta.activeMenu` 指向所属菜单。
- 设备和采集任务页面保持只读。当前管理端仅允许登记告警确认，提交前校验事件 ID 为正的安全整数。
- 在 `src/api/` 按业务模块定义请求函数和类型，公共类型放在 `src/types/`。复用 `@/utils/request`，请求路径不重复添加默认前缀 `/api`。
- 响应拦截器已返回响应体。函数直接返回实体、数组、`PageResult<T>` 或无内容响应对应的 Promise。分页读取 `records`、`total`、`page`、`size`。页面用 `errorMessage` 提取错误提示。
- 实时数据复用 `useTelemetry` 管理 `/ws/telemetry` 连接、超时和重连。切换查询条件或离开页面时取消过期请求，避免旧响应覆盖新数据。

## 时间与历史曲线

- 接口和 WebSocket 返回的时间字符串直接展示，空值显示为 `—`。页面、图表提示和无障碍标签不附加时区名称。
- 复用 `src/utils/history.ts` 处理历史查询。输入只补齐为 `yyyy-MM-dd HH:mm:ss.SSS`，不手动解析时间字符串。快捷范围、刷新时间和图表刻度使用浏览器本地时间，不指定时区或调整偏移。
- 历史曲线将采集时间原文交给 ECharts，保留同一毫秒内的不同样本。遇到 `BAD` 样本时断线并标记失败，不按采集周期推断漏采或插入虚拟样本。

## AI 格式化与提交

- 遵循 `.prettierrc.yaml`，使用两个空格缩进、单引号、无分号、LF 换行，打印宽度为 120。
- 使用 VS Code 手动编辑时，以 `frontend/` 为工作区文件夹。保留 `.vscode/settings.json` 中的 Prettier 保存时格式化和手动保存时的 ESLint 自动修复设置。
- 日常修改沿用现有风格。除非用户明确要求，不主动执行批量格式化或 ESLint 自动修复。
- 仅在用户授权提交后，提交前用 `pnpm exec prettier --write` 指定本次拟提交的源码路径。遇到部分暂存的文件，保留未暂存改动并只格式化拟提交的版本。提交前复核暂存差异。

## 验证

- 修改源码后运行 `pnpm format:check`、`pnpm lint`、`pnpm test` 和 `pnpm build`。构建会先检查 Vue 源码和 Node 配置，开发时可单独执行 `pnpm typecheck`。
- 使用 Vitest，测试文件放在对应模块旁并以 `.test.ts` 结尾。修改业务行为时同步补充相关测试。
- 交付前检查文件差异，说明验证结果及未执行的检查。

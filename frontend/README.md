# frontend · 春招陪练 Web（学生端 H5 + 管理后台）

技术栈：Vue 3 + Vite + TypeScript + Pinia + Vue Router + Element Plus + axios。

```bash
npm install
npm run dev        # http://localhost:5173 ，/api 代理到 127.0.0.1:8080
npm run build      # 产出 dist/，由 Nginx 托管
```

当前为脚手架（仅占位登录页）。页面清单、SSE 解析封装（`src/utils/sse.ts`）、路由守卫与三态规范见 `docs/06-模块开发手册.md` 第 8 节。

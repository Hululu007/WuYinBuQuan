# NAS Docker 部署：node 直跑 TypeScript 源码（Node 24 type stripping），无 tsc build 阶段。
# 构建上下文为仓库根目录（docker-compose.yml 已配 context: ..），但镜像只拷 server/src：
# server/src 零运行时依赖、只 import node 内置模块与同目录 .ts（transcode/lyrics），
# 不需要 protocol 包与 node_modules；ffmpeg 供 /api/transcode 转码。
# schema.sql 随 src 一起拷入，index.ts 按 src/db/schema.sql 相对路径查找，与本地直跑布局一致。
FROM node:24-alpine
RUN apk add --no-cache ffmpeg
WORKDIR /app
ENV NODE_ENV=production PORT=8787 DATA_DIR=/data MUSIC_DIR=/music
COPY server/src ./src
# /music 须可写：下载入库写 MUSIC_DIR/downloads（compose 中不要挂 :ro）
VOLUME ["/data", "/music"]
EXPOSE 8787
CMD ["node", "src/index.ts"]

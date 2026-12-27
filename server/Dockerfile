# NAS Docker 部署：node 直跑 TypeScript 源码（Node 24 type stripping），无 tsc build 阶段。
# 构建上下文为仓库根目录（docker-compose.yml 已配 context: ..），但镜像只拷 server/src：
# server/src 零运行时依赖、只 import node 内置模块与同目录 .ts（transcode/lyrics），
# 不需要 protocol 包与 node_modules；ffmpeg 供 /api/transcode 转码（ffprobe 供 MV 元数据探测），
# tzdata 让 compose 传入的 TZ（如 Asia/Shanghai）真正生效（alpine 默认只有 UTC）。
# schema.sql 随 src 一起拷入，index.ts 按 src/db/schema.sql 相对路径查找，与本地直跑布局一致。
# 目前没有发布到任何镜像仓库的预构建镜像，本镜像由用户在 NAS 上本地 build。
FROM node:24-alpine
# fix176 识曲正式依赖：python3+shazamio（Shazam 实验通道，
# MIT）+ chromaprint（fpcalc，AcoustID 指纹），不再启动时重装
RUN apk add --no-cache ffmpeg tzdata python3 py3-pip chromaprint \
 && pip3 install --no-cache-dir --break-system-packages shazamio
ARG SERVER_COMMIT=unknown
ARG SERVER_BUILD_TIME=unknown
ENV SERVER_COMMIT=$SERVER_COMMIT SERVER_BUILD_TIME=$SERVER_BUILD_TIME
WORKDIR /app
ENV NODE_ENV=production PORT=8787 DATA_DIR=/data MUSIC_DIR=/music
COPY server/src ./src
COPY server/tools ./tools
ENV SHAZAM_RECOGNITION_COMMAND="python3 /app/tools/shazam-recognize.py {file}" \
    RECOGNITION_FPCALC_COMMAND="fpcalc -json {file}"
# 不设 USER：默认 root 与旧版行为一致；NAS 上用 compose 的 user: "${PUID}:${PGID}"
# 切到曲库属主身份运行（/app 只读即可，代码不依赖 HOME/userInfo，见 docs/deploy.md 权限一节）。
# 不用 entrypoint 递归 chown：曲库可能很大且属主是用户的，自动改属主既慢又危险。
# /music 须可写：下载入库写 MUSIC_DIR/downloads（compose 中不要挂 :ro）
VOLUME ["/data", "/music"]
EXPOSE 8787
CMD ["node", "src/index.ts"]

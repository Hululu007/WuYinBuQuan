/**
 * fix182 服务器版本门禁：health 自报版本，杜绝靠猜是否已同步部署。
 * version/fix 随服务端改动同批更新（与客户端版本同号）；commit 与
 * buildTime 由构建时自动注入（Dockerfile ARG / compose build args /
 * 环境变量 SERVER_COMMIT、SERVER_BUILD_TIME），未注入时如实 unknown，
 * 不手写假提交号。
 */
export const SERVER_VERSION = process.env.SERVER_VERSION || "0.5.42";
export const SERVER_FIX = process.env.SERVER_FIX || "fix222";
export const SERVER_COMMIT = process.env.SERVER_COMMIT || "unknown";
export const SERVER_BUILD_TIME = process.env.SERVER_BUILD_TIME || "unknown";

/**
 * fix182 服务器版本门禁：health 自报版本，杜绝靠猜是否已同步部署。
 * version/fix 随服务端改动同批更新（与客户端版本同号）；commit 与
 * buildTime 由构建时自动注入（Dockerfile ARG / compose build args /
 * 环境变量 SERVER_COMMIT、SERVER_BUILD_TIME），未注入时如实 unknown，
 * 不手写假提交号。
 */
export const SERVER_VERSION = process.env.SERVER_VERSION || "0.5.83";
export const SERVER_FIX = process.env.SERVER_FIX || "fix263";
// fix256 小修 最低支持客户端版本号：health 自报，客户端据此
// 显示是否支持本版本客户端；协议向后兼容，门槛只随不兼容
// 变更上调
export const MIN_CLIENT_VERSION =
  process.env.MIN_CLIENT_VERSION || "0.5.0";
export const SERVER_COMMIT = process.env.SERVER_COMMIT || "unknown";
export const SERVER_BUILD_TIME = process.env.SERVER_BUILD_TIME || "unknown";

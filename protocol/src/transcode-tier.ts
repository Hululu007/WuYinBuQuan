/**
 * 客户端转码档位选择（纯逻辑，Android 侧 TranscodeTier.kt 镜像同语义）。
 * 原则：本地/NAS 原文件优先直出；仅当走服务端且网络受限或用户省流时转码。
 * 档位与服务端 /api/transcode 白名单对齐（mp3/aac/opus, 32-320kbps）。
 */
import type { TranscodeFormat } from "./api.js";

export type NetworkKind = "wifi" | "ethernet" | "cellular_5g" | "cellular_4g" | "cellular_slow" | "offline" | "unknown";
export type DataSaverMode = "off" | "auto" | "on";
export type SourceLocation = "local" | "nas" | "online";

export interface TranscodeTierInput {
  network: NetworkKind;
  dataSaver: DataSaverMode;
  source: SourceLocation;
  /** 源文件码率 kbps，未知传 null。 */
  sourceBitrateKbps: number | null;
  /** 用户手动档位覆盖（kbps），null=自动。 */
  manualBitrateKbps: number | null;
  /** 设备是否支持 opus 解码（老电视盒子常不支持）。 */
  supportsOpus: boolean;
}

export interface TranscodeDecision {
  /** true=请求服务端转码；false=直出原文件/在线直链。 */
  transcode: boolean;
  format: TranscodeFormat;
  bitrateKbps: number;
  reason: string;
}

const LADDER = [320, 256, 192, 128, 96, 64, 32] as const;

export function clampBitrate(kbps: number): number {
  return Math.min(320, Math.max(32, Math.round(kbps)));
}

/** 把目标码率向下吸附到档位阶梯（不高于目标的最近档）。 */
export function snapToLadder(targetKbps: number): number {
  const t = clampBitrate(targetKbps);
  for (const step of LADDER) if (step <= t) return step;
  return 32;
}

function networkCapKbps(network: NetworkKind): number {
  switch (network) {
    case "wifi": case "ethernet": return 320;
    case "cellular_5g": return 256;
    case "cellular_4g": return 128;
    case "cellular_slow": return 64;
    case "offline": return 0;
    case "unknown": return 128;
  }
}

export function chooseTranscodeTier(input: TranscodeTierInput): TranscodeDecision {
  const format: TranscodeFormat = input.supportsOpus ? "opus" : "mp3";
  if (input.source === "local") {
    return { transcode: false, format, bitrateKbps: 0, reason: "local file plays directly" };
  }
  if (input.network === "offline") {
    return { transcode: false, format, bitrateKbps: 0, reason: "offline: only local sources playable" };
  }
  if (input.manualBitrateKbps !== null) {
    const kbps = snapToLadder(input.manualBitrateKbps);
    // 手动档位不低于源码率时转码无收益，直出
    if (input.sourceBitrateKbps !== null && kbps >= input.sourceBitrateKbps) {
      return { transcode: false, format, bitrateKbps: 0, reason: "manual tier >= source bitrate" };
    }
    return { transcode: true, format, bitrateKbps: kbps, reason: "manual override" };
  }
  let cap = networkCapKbps(input.network);
  if (input.dataSaver === "on") cap = Math.min(cap, 96);
  else if (input.dataSaver === "auto" && input.network.startsWith("cellular")) {
    cap = Math.min(cap, 128);
  }
  // WiFi/有线且未开省流：直出保音质（NAS 局域网带宽充足）
  if ((input.network === "wifi" || input.network === "ethernet") && input.dataSaver === "off") {
    return { transcode: false, format, bitrateKbps: 0, reason: "unmetered network, direct stream" };
  }
  const kbps = snapToLadder(cap);
  if (input.sourceBitrateKbps !== null && kbps >= input.sourceBitrateKbps) {
    return { transcode: false, format, bitrateKbps: 0, reason: "source already at/below cap" };
  }
  return { transcode: true, format, bitrateKbps: kbps, reason: `network cap ${cap}kbps` };
}

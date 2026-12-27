#!/usr/bin/env python3
"""fix176 Shazam 实验识曲包装（仓库正式版，替代服务器 /opt 临时脚本）。

用法: shazam-recognize.py <片段文件>
stdout JSON 契约不变: {"candidates":[{"title","artists","confidence"}]}
无结果 {"candidates":[]}；失败退出码非 0 且 stderr 说明（不输出音频）。

预处理（真机两轮未识别根因修复）：ffmpeg 转 16k 单声道 +
loudnorm 响度归一 + 去头尾静音，避免开头静音稀释签名、
MIC 无 AGC 电平过低。ShazamIO 为 MIT 许可，外部调用不复制代码。
"""
import asyncio
import json
import subprocess
import sys
import tempfile
import os


def preprocess(src: str, dst: str) -> None:
    # silenceremove 去头静音；areverse+silenceremove+areverse 去尾
    af = (
        "silenceremove=start_periods=1:start_threshold=-45dB:"
        "start_silence=0.1,areverse,"
        "silenceremove=start_periods=1:start_threshold=-45dB:"
        "start_silence=0.1,areverse,"
        "loudnorm=I=-16:TP=-1.5:LRA=11"
    )
    cmd = [
        "ffmpeg", "-y", "-v", "error", "-i", src,
        "-ac", "1", "-ar", "16000", "-af", af, dst,
    ]
    subprocess.run(cmd, check=True, timeout=60)


async def recognize(path: str) -> dict:
    from shazamio import Shazam

    shazam = Shazam()
    out = await shazam.recognize(path)
    track = (out or {}).get("track") or {}
    title = track.get("title")
    if not title:
        return {"candidates": []}
    artist = track.get("subtitle") or ""
    return {
        "candidates": [
            {
                "title": title,
                "artists": [artist] if artist else [],
                "confidence": 0.9,
            }
        ]
    }


def main() -> int:
    if len(sys.argv) < 2:
        print("usage: shazam-recognize.py <file>", file=sys.stderr)
        return 2
    src = sys.argv[1]
    with tempfile.TemporaryDirectory() as tmp:
        dst = os.path.join(tmp, "clip16k.wav")
        try:
            preprocess(src, dst)
            target = dst if os.path.getsize(dst) > 1000 else src
        except Exception as e:  # 预处理失败回落原文件，不阻断识曲
            print(f"preprocess fallback: {e}", file=sys.stderr)
            target = src
        try:
            result = asyncio.run(recognize(target))
        except Exception as e:
            print(f"shazam failed: {e}", file=sys.stderr)
            return 1
    print(json.dumps(result, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

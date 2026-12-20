"""Measure desktop FFmpeg minterpolate with synthetic YUV video, independently of Android."""

import argparse
import statistics
import subprocess
import time


WIDTH, HEIGHT = 320, 180
PIXELS = WIDTH * HEIGHT
FRAME_SIZE = PIXELS * 3 // 2


def sample(x):
    plane = bytearray([16]) * PIXELS
    for j in range(64):
        start = (58 + j) * WIDTH + x
        plane[start:start + 64] = bytes(100 + (u * 23 + j * 17) % 120 for u in range(64))
    return plane + bytes([128]) * (PIXELS // 2)


def filter_spec(target, mode="mci"):
    return (f"minterpolate=fps={target}:mi_mode={mode}:mc_mode=obmc:me_mode=bilat:"
            "me=epzs:mb_size=16:search_param=16:scd=fdiff")


def check_motion(ffmpeg, rate):
    # A textured block travels 8 px per source frame, so its halfway position is known.
    source = b"".join(sample(8 + 8 * i) for i in range(rate))
    args = ["-f", "rawvideo", "-pix_fmt", "yuv420p", "-r", str(rate),
            "-s", f"{WIDTH}x{HEIGHT}", "-i", "pipe:0"]
    errors = {}
    for mode in ("mci", "dup", "blend"):
        raw = subprocess.run(
            [*ffmpeg, *args, "-vf", filter_spec(rate * 2, mode),
             "-f", "rawvideo", "-pix_fmt", "yuv420p", "pipe:1"],
            input=source, stdout=subprocess.PIPE, check=True, timeout=45,
        ).stdout
        count, remainder = divmod(len(raw), FRAME_SIZE)
        if remainder or count < 2 * rate - 4 or count > 2 * rate:
            raise ValueError(f"Unexpected frame count or incomplete output for {mode}: {len(raw)} bytes")
        diffs = []
        # Odd output frames are interpolated. Skip the filter's first/last boundary samples.
        for i in range(3, count - 2, 2):
            actual = raw[i * FRAME_SIZE:i * FRAME_SIZE + PIXELS]
            ideal = sample(8 + 4 * i)[:PIXELS]
            diffs.append(sum((a - b) ** 2 for a, b in zip(actual, ideal)) / PIXELS)
        errors[mode] = statistics.mean(diffs)
        print(f"{rate}->{rate * 2} {mode} frames={count} measured={len(diffs)} Y-MSE={errors[mode]:.3f}")
    if errors["mci"] >= 0.5 * min(errors["dup"], errors["blend"]):
        raise ValueError("Motion compensation failed the moving-block regression test")


def measure_throughput(ffmpeg, size, rate):
    elapsed = []
    for _ in range(3):
        start = time.perf_counter()
        subprocess.run(
            [*ffmpeg, "-f", "lavfi", "-i", f"testsrc2=size={size}:rate={rate}:duration=1",
             "-vf", filter_spec(rate * 2), "-f", "null", "-"],
            check=True, timeout=45,
        )
        elapsed.append(time.perf_counter() - start)
    median = statistics.median(elapsed)
    print(f"{size} {rate}->{rate * 2} median={median:.3f}s realtime={1 / median:.2f}x")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffmpeg", default="ffmpeg", help="Path to a desktop FFmpeg with minterpolate")
    parser.add_argument("--benchmark", action="store_true", help="Also measure single-filter-thread throughput")
    options = parser.parse_args()
    base = [options.ffmpeg, "-v", "error", "-filter_threads", "1"]
    for fps in (24, 30):
        check_motion(base, fps)
    if options.benchmark:
        for resolution in ("640x360", "1280x720"):
            for fps in (24, 30):
                measure_throughput(base, resolution, fps)

"""Evaluate the shipped weights on local, labelled video samples without retraining.

Pass a directory with CATEGORY/sharp/ and CATEGORY/soft/ video folders for
low_light, animation, screen_recording, noisy, portrait or other categories.
Each input clip should have a consistent focus label. Sample once per second.
"""
import argparse
from pathlib import Path

import cv2
import numpy as np
from sklearn.metrics import precision_score, recall_score, roc_auc_score


def load_weights():
    path = Path(__file__).resolve().parents[1] / "app/src/main/assets/focus.bin"
    raw = path.read_bytes()
    if raw[:4] != b"SCF1":
        raise ValueError("Unrecognized focus model")
    values = np.frombuffer(raw[4:], dtype="<f4")
    mean, scale = values[:18], values[18:36]
    layers = []
    pos = 36
    for cols, rows in [(18, 16), (16, 8), (8, 1)]:
        end = pos + cols * rows
        layers.append((values[pos:end].reshape(rows, cols), values[end:end + rows]))
        pos = end + rows
    if pos != values.size:
        raise ValueError("Unexpected weights")
    return mean, scale, layers


def score_tile(tile, model):
    mean, scale, layers = model
    image = tile.astype(np.float32)
    center = image[4:36, 4:36]
    features = []
    for d in (1, 2, 4):
        left, right = image[4:36, 4-d:36-d], image[4:36, 4+d:36+d]
        up, down = image[4-d:36-d, 4:36], image[4+d:36+d, 4:36]
        grad = abs(center - right) + abs(center - down)
        lap = abs(4 * center - left - right - up - down)
        for x in (grad, lap):
            features.extend((x.mean(), np.sqrt(np.mean(x * x)), x.max()))
    if features[14] < 36 or features[13] < 7:
        return 0.0
    x = (np.log1p(features) - mean) / scale
    for i, (w, b) in enumerate(layers):
        x = w @ x + b
        if i < 2:
            x = np.maximum(x, 0)
    return float(1 / (1 + np.exp(-np.clip(x[0], -80, 80))))


def score_frame(y, model):
    h, w = y.shape
    if min(h, w) < 40:
        return 0.0
    points = [(x, z) for x in (2, 6, 10, 14) for z in (2, 6, 10, 14)]
    points += [(x, z) for x in (7, 8, 9) for z in (7, 8, 9)]
    best = 0.0
    for side in (40, 80):
        if side == 80 and (best >= .9 or min(w, h) < 480):
            break
        scores = []
        for cx, cy in points:
            x = min(max(cx * w // 16 - side // 2, 0), w - side)
            z = min(max(cy * h // 16 - side // 2, 0), h - side)
            tile = y[z:z+side, x:x+side]
            if side == 80:
                tile = tile.reshape(40, 2, 40, 2).sum(axis=(1, 3)) // 4
            scores.append(score_tile(tile, model))
        best = max(best, np.mean(sorted(scores)[-4:]) * (1 if side == 40 else .9))
    return best


def evaluate(root):
    model = load_weights()
    for category in sorted(p for p in root.iterdir() if p.is_dir()):
        labels, predictions = [], []
        for label, folder in enumerate(("soft", "sharp")):
            for video in sorted((category / folder).glob("*")):
                if not video.is_file():
                    continue
                reader = cv2.VideoCapture(str(video))
                try:
                    if not reader.isOpened():
                        raise ValueError(f"Could not open {video.name}")
                    step = max(1, round(reader.get(cv2.CAP_PROP_FPS)))
                    n = 0
                    while reader.grab():
                        if n % step == 0:
                            ok, rgb = reader.retrieve()
                            if ok:
                                y = cv2.cvtColor(rgb, cv2.COLOR_BGR2YUV)[:, :, 0]
                                predictions.append(score_frame(y, model))
                                labels.append(label)
                        n += 1
                finally:
                    reader.release()
        if len(set(labels)) != 2:
            print(category.name, "needs samples from both classes")
            continue
        print(category.name, len(labels), "frames, AUC", roc_auc_score(labels, predictions))
        for threshold in (.60, .75, .90):
            picks = np.asarray(predictions) >= threshold
            print(threshold, "precision", precision_score(labels, picks, zero_division=0),
                  "recall", recall_score(labels, picks, zero_division=0))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("samples", type=Path)
    evaluate(parser.parse_args().samples)

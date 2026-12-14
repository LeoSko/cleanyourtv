"""Time-of-day edits of one picture with Ideogram 4.6 Dev on the home PC's ComfyUI (docs/live-sky.md).

ComfyUI runs on Windows (E:\\git\\ComfyUI_windows_portable); this module starts it for a batch (or adopts one already up), sends one
graph per edit over its HTTP API and stops it again, so its VRAM is free for games between runs.
"""

import json
import os
import subprocess
import time
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

PORTABLE = Path(os.getenv("SKY_COMFY_DIR", "/mnt/e/git/ComfyUI_windows_portable"))
PORT = 8188
# The systemd user timer has no Windows PATH: call the Windows tools by their full paths.
SYSTEM32 = Path("/mnt/c/Windows/System32")
# The sampler of ComfyUI's Ideogram 4.6 image edit template: 12 steps, no CFG, Ideogram4Scheduler settings.
SCHEDULE = {"steps": 12, "mu": 1.25, "std": 2.25, "alpha": 0.25}
KEEP = (
    " Keep every object, the framing, the camera position and the composition exactly as they are."
    " Add nothing that is not in the photograph: no buildings, houses, city, street lights, land or animals."
)
# Any mention of the sun, even "no sun disc", paints one (FLEET-350, FLEET-354): the dusk prompt names no sun.
NO_SKY_BODIES = " No sun disc, no moon and no stars in the sky."
# Comfy-Org/Real-ESRGAN_repackaged, in ComfyUI/models/upscale_models.
UPSCALER = "RealESRGAN_x4plus.safetensors"
# The launcher draws the real sun, moon and stars: the variants only carry the light and the mood.
PROMPTS = {
    "dawn": "The same photograph at sunrise. The sun is just below the left edge of the"
    " frame, so warm golden light comes from the left and long soft shadows fall to the right. The sky"
    " is pale pink and orange near the horizon." + NO_SKY_BODIES + KEEP,
    "dusk": "The same photograph in the evening, at the end of the day. Warm orange light"
    " comes low from the right, so long shadows fall to the left. The sky glows orange and red near the"
    " horizon." + KEEP,
    "blue": "The same photograph at blue hour, twenty minutes after sunset. Deep blue sky"
    " with a faint warm glow at the horizon, cool blue shading, and street lights and windows that just"
    " came on, only where the photograph already has them." + NO_SKY_BODIES + KEEP,
    "night": "The same photograph late at night. Dark navy sky with no stars, the clouds"
    " exactly where the photograph has them, only darker, and the land in cool, desaturated blue-grey moonlight: rocks, plants and ground lose their"
    " daytime colour and no red or orange glow remains on them. Warm lit windows, street lights and"
    " lamps only where the photograph already has them. Unlit nature stays dark."
    + NO_SKY_BODIES
    + KEEP,
}
# The wide (32:9) day picture for two side-by-side screens. The edit gets the 16:9 picture and a 32:9 output
# size, and paints the sides itself. Given a 32:9 canvas with blurred sides instead, it handed the blur back
# for every seed (FLEET-378).
OUTPAINT = (
    "The same photograph as a much wider panorama, twice as wide: the whole of image 1 in"
    " the middle at the same size, and the scene continued to the left and right as one natural wide"
    " photograph with the same camera, light, colours and season. New shapes, not mirror images."
)
# The output size of the outpaint edit, 32:9 at about 1.2 MP; Real-ESRGAN brings it to two 4K screens.
OUTPAINT_SIZE = (2048, 576)
# The day variant of a photo taken at sunrise, sunset or night: otherwise the screens show it all day.
# It names no sun at all, and so leaves out KEEP: any mention of the sun, even "no sun", paints one in.
DAYLIGHT = (
    "The same photograph at noon on a bright clear day. Even, neutral white daylight"
    " falls on the scene from above, so shadows are short and the light is cool, with no golden or warm"
    " tone. The sky is a clean, even blue, with white clouds where the photograph has clouds. No pink, orange or purple tint remains on the sky, water or land."
    " Keep every object, the framing, the camera position and the composition exactly as they are."
)


def host() -> str:
    """The Windows host as WSL (NAT) sees it: the default gateway."""
    route = subprocess.run(
        ["ip", "route"], capture_output=True, text=True, check=True
    ).stdout
    return next(
        line.split()[2] for line in route.splitlines() if line.startswith("default")
    )


def stop():
    """Stops ComfyUI on PORT, whoever started it: a run killed before its exit leaves it holding 25+ GB."""
    # cmd.exe's child keeps running when cmd dies: stop the server by its port.
    subprocess.run(
        [
            str(SYSTEM32 / "WindowsPowerShell/v1.0/powershell.exe"),
            "-NoProfile",
            "-Command",
            (
                f"Get-NetTCPConnection -LocalPort {PORT} -State Listen"
                " | ForEach-Object { Stop-Process -Id $_.OwningProcess -Force }"
            ),
        ],
        capture_output=True,
        check=False,
    )


class Comfy:
    def __init__(self):
        self.base = f"http://{host()}:{PORT}"

    def __enter__(self):
        if not self._up():
            cmd = (
                f"set PYTHONUTF8=1&& cd /d {self._win(PORTABLE)} && python_embeded\\python.exe -s ComfyUI\\main.py"
                f" --listen 0.0.0.0 --port {PORT} --disable-auto-launch"
            )
            subprocess.Popen(
                [str(SYSTEM32 / "cmd.exe"), "/c", cmd],
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
            )
            deadline = time.time() + 300
            while not self._up():
                if time.time() > deadline:
                    raise RuntimeError("ComfyUI did not start in 5 min")
                time.sleep(3)
        return self

    def __exit__(self, *_exc):
        stop()

    @staticmethod
    def _win(path: Path) -> str:
        return subprocess.run(
            ["wslpath", "-w", str(path)], capture_output=True, text=True, check=True
        ).stdout.strip()

    def _up(self) -> bool:
        try:
            urllib.request.urlopen(self.base + "/system_stats", timeout=3).read()
            return True
        except OSError:
            return False

    def _json(self, path: str, body=None):
        data = None if body is None else json.dumps(body).encode()
        req = urllib.request.Request(
            self.base + path, data=data, headers={"Content-Type": "application/json"}
        )
        with urllib.request.urlopen(req, timeout=60) as r:
            return json.loads(r.read())

    def upload(self, image: Path) -> str:
        boundary = uuid.uuid4().hex
        body = (
            (
                f'--{boundary}\r\nContent-Disposition: form-data; name="overwrite"\r\n\r\ntrue\r\n'
                f'--{boundary}\r\nContent-Disposition: form-data; name="image"; filename="{image.name}"\r\n'
                "Content-Type: image/jpeg\r\n\r\n"
            ).encode()
            + image.read_bytes()
            + f"\r\n--{boundary}--\r\n".encode()
        )
        req = urllib.request.Request(
            self.base + "/upload/image",
            data=body,
            headers={"Content-Type": f"multipart/form-data; boundary={boundary}"},
        )
        with urllib.request.urlopen(req, timeout=60) as r:
            return json.loads(r.read())["name"]

    def edit(self, *args, **kwargs) -> bytes:
        """Runs one edit (graph()'s arguments) and returns the PNG bytes."""
        return self._run(graph(*args, **kwargs))

    def upscale(self, uploaded: str, size: tuple[int, int]) -> bytes:
        """The uploaded picture AI-upscaled to exactly size, as PNG bytes; no edit."""
        nodes = {
            "load": {"class_type": "LoadImage", "inputs": {"image": uploaded}},
            **upscale_nodes(["load", 0], size),
        }
        nodes["save"] = save_node(["fit", 0])
        return self._run(nodes)

    def free(self):
        """Unloads the models from VRAM, for the vision model; the next job loads them again."""
        # The reply has no body, so not _json.
        req = urllib.request.Request(
            self.base + "/free",
            data=json.dumps({"unload_models": True, "free_memory": True}).encode(),
            headers={"Content-Type": "application/json"},
        )
        urllib.request.urlopen(req, timeout=60).close()

    def _run(self, nodes: dict) -> bytes:
        queued = self._json("/prompt", {"prompt": nodes})["prompt_id"]
        deadline = time.time() + 900
        while time.time() < deadline:
            done = self._json(f"/history/{queued}").get(queued)
            if done:
                if done["status"].get("status_str") == "error":
                    raise RuntimeError(f"ComfyUI run failed: {done['status']}")
                out = next(iter(done["outputs"].values()))["images"][0]
                query = urllib.parse.urlencode(
                    {k: out[k] for k in ("filename", "subfolder", "type")}
                )
                with urllib.request.urlopen(
                    f"{self.base}/view?{query}", timeout=60
                ) as r:
                    return r.read()
            time.sleep(2)
        raise RuntimeError("ComfyUI run took over 15 min")


# The fixed nodes of the edit graph: ideogram-ai/Ideogram-4.6-dev-Comfy int8 weights, the Flux.2 VAE.
MODELS = {
    "unet": {
        "class_type": "UNETLoader",
        "inputs": {
            "unet_name": "ideogram_4.6_int8_convrot.safetensors",
            "weight_dtype": "default",
        },
    },
    "clip": {
        "class_type": "CLIPLoader",
        "inputs": {
            "clip_name": "qwen3vl_8b_int8_convrot.safetensors",
            "type": "ideogram4",
            "device": "default",
        },
    },
    "vae": {
        "class_type": "VAELoader",
        "inputs": {"vae_name": "flux2-vae.safetensors"},
    },
    "sampler": {
        "class_type": "KSamplerSelect",
        "inputs": {"sampler_name": "euler"},
    },
}


def graph(
    uploaded: str,
    prompt: str,
    seed: int,
    megapixels: float,
    size: tuple[int, int] | None = None,
    out: tuple[int, int] | None = None,
    refs: tuple[str, ...] = (),
    magic: bool = False,
) -> dict:
    """ComfyUI's Ideogram 4.6 image edit template without the snapback, in ComfyUI's API format. The uploaded
    picture, scaled to megapixels, is image 1; refs are image 2, 3, ... of the prompt. The output has the size
    of image 1, or out.

    With magic, the magic prompt LoRA rewrites the prompt into the caption Ideogram 4.6 was trained on, reading
    the images too: the drawn logos take on the scene's materials only so. The relights go without it: with it
    a dusk paints the snow red (SKY-75).

    With size, Real-ESRGAN x4 upscales the edit and Lanczos brings it to exactly that size: an edit of a
    wide picture comes out near 5300x1500, under the 7680x2160 of two 4K screens.
    """
    nodes = {
        **MODELS,
        "load": {"class_type": "LoadImage", "inputs": {"image": uploaded}},
        "scale": {
            "class_type": "ImageScaleToTotalPixels",
            "inputs": {
                "image": ["load", 0],
                "upscale_method": "lanczos",
                "megapixels": megapixels,
                "resolution_steps": 32,
            },
        },
        "text": {
            "class_type": "CLIPTextEncode",
            "inputs": {"clip": ["clip", 0], "text": prompt},
        },
        "cond": {
            "class_type": "ReferenceMultiLatent",
            "inputs": {
                "positive": ["text", 0],
                "vae": ["vae", 0],
                "resolution": "keep resolution",
                "images.image0": ["scale", 0],
            },
        },
        "noise": {"class_type": "RandomNoise", "inputs": {"noise_seed": seed}},
        "guider": {
            "class_type": "BasicGuider",
            "inputs": {"model": ["unet", 0], "conditioning": ["cond", 0]},
        },
        "run": {
            "class_type": "SamplerCustomAdvanced",
            "inputs": {
                "noise": ["noise", 0],
                "guider": ["guider", 0],
                "sampler": ["sampler", 0],
                "sigmas": ["sigmas", 0],
                "latent_image": ["cond", 2],
            },
        },
        "decode": {
            "class_type": "VAEDecode",
            "inputs": {"samples": ["run", 0], "vae": ["vae", 0]},
        },
        "save": save_node(["decode", 0]),
    }
    if out:
        nodes["empty"] = {
            "class_type": "EmptyFlux2LatentImage",
            "inputs": {"width": out[0], "height": out[1], "batch_size": 1},
        }
        nodes["run"]["inputs"]["latent_image"] = ["empty", 0]
        nodes["sigmas"] = sigmas_node(out[0], out[1])
    else:
        nodes["dims"] = {
            "class_type": "GetImageSize",
            "inputs": {"image": ["scale", 0]},
        }
        nodes["sigmas"] = sigmas_node(["dims", 0], ["dims", 1])
    for n, ref in enumerate(refs, start=1):
        nodes[f"ref{n}"] = {"class_type": "LoadImage", "inputs": {"image": ref}}
        nodes[f"grid{n}"] = {
            "class_type": "ResizeImageMaskNode",
            "inputs": {
                "input": [f"ref{n}", 0],
                "resize_type": "stretch to multiple",
                "resize_type.multiple": 32,
                "scale_method": "lanczos",
            },
        }
        nodes["cond"]["inputs"][f"images.image{n}"] = [f"grid{n}", 0]
    if magic:
        nodes |= magic_nodes(nodes, prompt, seed)
    if size:
        nodes |= upscale_nodes(["decode", 0], size)
        nodes["save"] = save_node(["fit", 0])
    return nodes


def magic_nodes(nodes: dict, prompt: str, seed: int) -> dict:
    """The magic prompt over the graph's reference images, its caption fed to the text encoder without the LoRA."""
    images = {
        f"images.image{int(k.removeprefix('images.image')) + 1}": v
        for k, v in nodes["cond"]["inputs"].items()
        if k.startswith("images.image")
    }
    nodes["text"]["inputs"]["text"] = ["magic", 0]
    return {
        "lora": {
            "class_type": "LoraLoader",
            "inputs": {
                "model": ["unet", 0],
                "clip": ["clip", 0],
                "lora_name": "qwen3vl_8b_ideogram_4.6_magic_prompt_lora_bf16.safetensors",
                "strength_model": 0.0,
                "strength_clip": 1.0,
            },
        },
        "magic": {
            "class_type": "Ideogram46MagicPrompt",
            "inputs": {
                "clip": ["lora", 1],
                "prompt": prompt,
                "seed": seed,
                "max_length": 2048,
                "temperature": 0.7,
                "top_k": 20,
                "top_p": 0.8,
                **images,
            },
        },
    }


def sigmas_node(width, height) -> dict:
    return {
        "class_type": "Ideogram4Scheduler",
        "inputs": {"width": width, "height": height, **SCHEDULE},
    }


def save_node(image: list) -> dict:
    return {
        "class_type": "SaveImage",
        "inputs": {"images": image, "filename_prefix": "sky"},
    }


def upscale_nodes(image: list, size: tuple[int, int]) -> dict:
    """Real-ESRGAN x4 on image, then Lanczos to exactly size; the result is node "fit"."""
    return {
        "upscaler": {
            "class_type": "UpscaleModelLoader",
            "inputs": {"model_name": UPSCALER},
        },
        "upscale": {
            "class_type": "ImageUpscaleWithModel",
            "inputs": {"upscale_model": ["upscaler", 0], "image": image},
        },
        "fit": {
            "class_type": "ImageScale",
            "inputs": {
                "image": ["upscale", 0],
                "upscale_method": "lanczos",
                "width": size[0],
                "height": size[1],
                "crop": "disabled",
            },
        },
    }

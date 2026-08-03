# AI environment setup (WSL2 + RTX 5060)

| Item | Value |
|---|---|
| Dev machine | Windows 11 + WSL2 (Ubuntu 24.04) |
| GPU | RTX 5060 (Blackwell, sm_120) |
| RAM | 32 GB |
| PyTorch | **cu128 wheels required** |
| Target device | Google Pixel 10 |

---

## 0. Read this first: three mistakes that cost a day each

### Do not `apt install nvidia-*` inside WSL

WSL's GPU support comes from Microsoft's **pre-installed passthrough libraries**
in `/usr/lib/wsl/lib/`. Installing the Linux NVIDIA driver overwrites them and
breaks GPU support that was working fine, with confusing symptoms (`nvidia-smi`
still runs, but torch sees no device).

Inside WSL, install **only the CUDA toolkit if you actually need it**. The
driver is always Windows' job. In practice the cu128 PyTorch wheels bundle their
own CUDA runtime, so usually you need to install nothing at all.

### Do not put virtualenvs or datasets under `/mnt/c/`

`/mnt/c/` goes through the 9P protocol. Reading hundreds of thousands of small
images there is an order of magnitude slower than ext4, and the GPU spends most
of training waiting on I/O. `paths.py` has a check that raises if a path starts
with `/mnt/`.

### cu121 will not work

The RTX 5060 is Blackwell, compute capability **sm_120**. cu121 wheels contain
no sm_120 kernels. They install cleanly, `import torch` works, and
`torch.cuda.is_available()` may even return True -- but the first real kernel
fails, with an error message that does not point at the cause.

---

## 1. `.wslconfig`

This file lives on the **Windows side** and is outside the repo, so no script
can create it. Create it by hand:

`C:\Users\<your-username>\.wslconfig`

```ini
[wsl2]
memory=24GB
processors=12
swap=8GB
```

Leave 8GB for Windows. Set `memory` too high and `cache=ram` will grab a dozen
GB at the start of training, Windows starts paging, and the whole machine locks
up.

Run `wsl --shutdown` in PowerShell afterwards for the change to take effect.

---

## 2. Directory layout

Data, virtualenvs and training output all live outside the repo on ext4:

```
~/ecosort              the repo clone (training side)
~/ecosort-data/        datasets
~/ecosort-runs/        training output
~/ecosort-venv/        training environment
~/ecosort-venv-export/ export environment
```

---

## 3. Training environment

```bash
make setup-train
```

which is equivalent to:

```bash
python3 -m venv ~/ecosort-venv
source ~/ecosort-venv/bin/activate
pip install torch torchvision --index-url https://download.pytorch.org/whl/cu128
pip install ultralytics fiftyone
```

torch must be installed by **its own command**. Putting `--index-url` inside a
requirements file points the whole file at PyTorch's index, where ultralytics
and fiftyone do not exist.

### FiftyOne's cache location

Append to `~/.bashrc`:

```bash
export FIFTYONE_DATABASE_DIR=$HOME/ecosort-data/.fiftyone
```

Without it, FiftyOne writes tens of GB of cache to its default location
(`~/.fiftyone`), which sits outside our data-directory plan and is easy to miss
when cleaning up.

**This line only covers interactive shells.** Ubuntu's `~/.bashrc` starts with

```sh
case $- in
    *i*) ;;
      *) return;;
esac
```

so anything non-interactive -- `bash -lc`, a make recipe, CI -- never sees the
export. Since getting this wrong fails silently, the pipeline does not rely on
it: `ecosort.paths.ensure_fiftyone_env()` sets the variable from `paths.yaml`
before `fiftyone` is imported, and `01`/`02` call it. An
already-set `FIFTYONE_DATABASE_DIR` still wins, so you can override it.

The `~/.bashrc` line is still worth having -- it covers ad-hoc commands like
`fiftyone app launch`, which do not go through our code.

### Verify

```bash
make verify-gpu
```

must print:

```
True
NVIDIA GeForce RTX 5060
```

If it prints `False`, check in this order: the Windows-side driver version ->
`wsl --shutdown` and restart -> confirm you installed cu128 and not cu121 ->
check whether a Linux NVIDIA driver was ever installed by mistake.

---

## 4. Export environment (must be separate)

```bash
make setup-export
```

Why it cannot share the training environment: the LiteRT export chain is
`ONNX -> onnx2tf -> TFLite`, which drags in tensorflow and a whole set of
protobuf / numpy version constraints that conflict head-on with the training
side's torch + fiftyone. Forcing both into one venv makes pip backtrack
endlessly and leaves neither working.

Export needs no GPU; CPU torch is enough.

---

## 5. Local path config

```bash
cp ai/configs/paths.example.yaml ai/configs/paths.yaml
```

Replace `<you>` with your WSL username. `paths.yaml` is gitignored -- everyone's
machine differs, so do not commit it.

---

## 6. Smoke test

```bash
source ~/ecosort-venv/bin/activate
yolo train model=yolo26n.pt data=coco8.yaml epochs=3 imgsz=320 device=0
```

If this finishes, the torch + CUDA + ultralytics chain works. coco8 is
ultralytics' built-in 8-image dataset; it has nothing to do with our data and
takes well under a minute.

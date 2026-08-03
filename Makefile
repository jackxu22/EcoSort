# EcoSort. This Makefile runs inside WSL (Ubuntu 24.04) only; it is not meant
# for Windows. The Windows clone exists solely to open android/ in Android Studio.
#
# Both virtualenvs live outside the repo on ext4. Do not move them into the
# repo, and never onto /mnt/c/.

SHELL := /bin/bash
.SHELLFLAGS := -eu -o pipefail -c

VENV_TRAIN  := $(HOME)/ecosort-venv
VENV_EXPORT := $(HOME)/ecosort-venv-export
PY_TRAIN    := $(VENV_TRAIN)/bin/python
PY_EXPORT   := $(VENV_EXPORT)/bin/python

TORCH_CUDA_INDEX := https://download.pytorch.org/whl/cu128
TORCH_CPU_INDEX  := https://download.pytorch.org/whl/cpu

# make export WEIGHTS=~/ecosort-runs/yolo26n_320/weights/best.pt VERSION=0.1.0
VERSION ?= 0.1.0
WEIGHTS ?=

.DEFAULT_GOAL := help
.PHONY: help setup-train setup-export verify-gpu data train export check clean-runs

help:
	@echo "EcoSort:"
	@echo "  make setup-train    create $(VENV_TRAIN) (cu128 torch + ultralytics + fiftyone)"
	@echo "  make setup-export   create $(VENV_EXPORT) (separate; deps conflict with training)"
	@echo "  make verify-gpu     must print True and NVIDIA GeForce RTX 5060"
	@echo "  make data           01 -> 02 -> 03, rebuild the dataset end to end"
	@echo "  make train          04, train YOLO26-n"
	@echo "  make export         05 -> 06, export the LiteRT triple (needs WEIGHTS= and VERSION=)"
	@echo "  make check          pytest + class consistency + models/ contract"

# ---------------------------------------------------------------- environment

setup-train:
	python3 -m venv $(VENV_TRAIN)
	$(PY_TRAIN) -m pip install --upgrade pip
	@echo ">> torch must come from cu128: the RTX 5060 is Blackwell (sm_120);"
	@echo ">> cu121 installs but cannot run a kernel on it."
	$(PY_TRAIN) -m pip install torch torchvision --index-url $(TORCH_CUDA_INDEX)
	$(PY_TRAIN) -m pip install -r ai/requirements-train.txt
	@echo ">> Remember to add this to ~/.bashrc:"
	@echo "   export FIFTYONE_DATABASE_DIR=\$$HOME/ecosort-data/.fiftyone"
	@echo ">> Otherwise FiftyOne writes tens of GB of cache to its default"
	@echo ">> location. See ai/ENVIRONMENT.md."

setup-export:
	python3 -m venv $(VENV_EXPORT)
	$(PY_EXPORT) -m pip install --upgrade pip
	@echo ">> Export needs no GPU; CPU torch is enough."
	$(PY_EXPORT) -m pip install torch --index-url $(TORCH_CPU_INDEX)
	$(PY_EXPORT) -m pip install -r ai/requirements-export.txt

verify-gpu:
	@$(PY_TRAIN) -c "import torch; ok=torch.cuda.is_available(); print(ok); print(torch.cuda.get_device_name(0) if ok else 'no CUDA device'); print('torch', torch.__version__, '| cuda', torch.version.cuda)"

# ---------------------------------------------------------------- data

data:
	$(PY_TRAIN) ai/scripts/01_fetch_openimages.py
	$(PY_TRAIN) ai/scripts/02_fetch_coco.py
	$(PY_TRAIN) ai/scripts/03_merge_split.py

# ---------------------------------------------------------------- training

train:
	$(PY_TRAIN) ai/scripts/04_train.py

# ---------------------------------------------------------------- export

export:
	@if [ -z "$(WEIGHTS)" ]; then \
		echo "usage: make export WEIGHTS=~/ecosort-runs/<run>/weights/best.pt VERSION=0.1.0" >&2; \
		exit 1; \
	fi
	$(PY_EXPORT) ai/scripts/05_export_litert.py "$(WEIGHTS)" --version "$(VERSION)"
	$(PY_EXPORT) ai/scripts/06_gen_labels_txt.py --version "$(VERSION)"
	$(PY_EXPORT) ai/scripts/06_gen_labels_txt.py --verify-all

# ---------------------------------------------------------------- checks

check:
	cd ai && $(PY_TRAIN) -m pytest
	$(PY_TRAIN) ai/scripts/06_gen_labels_txt.py --verify-all

clean-runs:
	@echo "This deletes every training output under $(HOME)/ecosort-runs."
	@read -p "Are you sure? [y/N] " ans && [ "$$ans" = "y" ]
	rm -rf $(HOME)/ecosort-runs/*

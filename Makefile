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

# make export WEIGHTS=~/ecosort-runs/yolo26n_320_c12/weights/best.pt VERSION=0.1.0
VERSION ?= 0.1.0
WEIGHTS ?=

.DEFAULT_GOAL := help
.PHONY: help setup-train setup-export verify-gpu data data-coco carve train eval export check clean-runs

help:
	@echo "EcoSort:"
	@echo "  make setup-train    create $(VENV_TRAIN) (cu128 torch + ultralytics + fiftyone)"
	@echo "  make setup-export   create $(VENV_EXPORT) (separate; deps conflict with training)"
	@echo "  make verify-gpu     must print True and NVIDIA GeForce RTX 5060"
	@echo "  make data           01 -> 05, then the merge in 07; rebuild the dataset"
	@echo "  make data-coco      fetch_coco.py alone; COCO is disabled in label_map.yaml"
	@echo "  make carve          06, re-carve the held-out set (rarely -- see the target)"
	@echo "  make train          08, train YOLO26-n"
	@echo "  make eval           09, score WEIGHTS= against the held-out set"
	@echo "  make export         10 -> 11, export the LiteRT triple (needs WEIGHTS= and VERSION=)"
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
	@echo ">> torchvision must be installed HERE, from the same index, and with"
	@echo ">> the explicit +cpu build tag. Installing torch alone lets"
	@echo ">> requirements-export.txt pull torchvision from PyPI instead, whose"
	@echo ">> version number matches but whose binary links against the CUDA"
	@echo ">> torch. pip sees the version as satisfied and leaves it. The result"
	@echo ">> imports far enough to look fine and then fails with"
	@echo ">> 'operator torchvision::nms does not exist' the first time anything"
	@echo ">> touches a torchvision op."
	$(PY_EXPORT) -m pip install torch torchvision --index-url $(TORCH_CPU_INDEX)
	$(PY_EXPORT) -m pip install -r ai/requirements-export.txt
	@$(PY_EXPORT) -c "import torch, torchvision; torch.ops.torchvision.nms; print('>> torch', torch.__version__, '+ torchvision', torchvision.__version__, 'ops OK')"

verify-gpu:
	@$(PY_TRAIN) -c "import torch; ok=torch.cuda.is_available(); print(ok); print(torch.cuda.get_device_name(0) if ok else 'no CUDA device'); print('torch', torch.__version__, '| cuda', torch.version.cuda)"

# ---------------------------------------------------------------- data

# Every enabled source in label_map.yaml, in order, then the merge. The
# numbers on the scripts are the order they run in; 06 (carve) is separate
# because it must not run on every rebuild. If a source
# is not in this list it is not in the dataset, however faithfully its fetch
# script is committed -- that is how TACO came to be left out once already.
#
# 04 needs the Drinking Waste archive downloaded first (Kaggle login required):
#
#     kaggle auth login
#     kaggle datasets download arkadiyhacks/drinking-waste-classification \
#         --unzip -p <data_root>/zoo/drinking_waste
#
# 05 needs the Roboflow export unzipped into <data_root>/zoo/roboflow/. At
# 16.5 GB unpacked it is downloaded by hand rather than by the script:
#
#     https://universe.roboflow.com/goeys-workspace/ai-smart-recycling-assitant
#
# Run it with --dry-run first. It reports the whole funnel in under a minute
# and writes nothing, which is the cheapest way to catch a mapping mistake.
data:
	$(PY_TRAIN) ai/scripts/01_fetch_openimages.py
	$(PY_TRAIN) ai/scripts/02_fetch_taco.py
	$(PY_TRAIN) ai/scripts/03_fetch_hf_garbage.py
	$(PY_TRAIN) ai/scripts/04_fetch_drinking_waste.py
	$(PY_TRAIN) ai/scripts/05_fetch_roboflow.py --source roboflow
	$(PY_TRAIN) ai/scripts/05_fetch_roboflow.py --source roboflow_plastic
	$(PY_TRAIN) ai/scripts/07_merge_split.py

# COCO is `enabled: false` in label_map.yaml -- its `bottle` and `cup` classes
# describe shape, not material (see docs/decisions/0002-label-mapping.md), so it
# is kept out of `make data`. Run this only if you are re-opening that decision.
data-coco:
	$(PY_TRAIN) ai/scripts/fetch_coco.py

# ---------------------------------------------------------------- held-out

# Deliberately NOT part of `make data`. Re-carving replaces the one artifact
# here that nothing else can regenerate, and it makes every previously measured
# number incomparable -- a different ruler, not a better reading of the old one.
# Run it when the class list changes or the split is known to be compromised,
# and commit the manifest on its own.
#
# --dry-run reports the plan and writes nothing; start there.
carve:
	$(PY_TRAIN) ai/scripts/06_carve_heldout.py $(ARGS)

# ---------------------------------------------------------------- training

train:
	$(PY_TRAIN) ai/scripts/08_train.py

# ---------------------------------------------------------------- evaluation

# Runs in the TRAINING venv, unlike export. Pass VERSION= as well to write the
# metrics into that model card:
#
#     make eval WEIGHTS=~/ecosort-runs/<run>/weights/best.pt VERSION=0.1.0
eval:
	@if [ -z "$(WEIGHTS)" ]; then \
		echo "usage: make eval WEIGHTS=~/ecosort-runs/<run>/weights/best.pt [VERSION=0.1.0]" >&2; \
		exit 1; \
	fi
	$(PY_TRAIN) ai/scripts/09_eval_heldout.py "$(WEIGHTS)" \
		$(if $(wildcard models/$(VERSION)/model_card.json),--write-card "$(VERSION)",)

# ---------------------------------------------------------------- export

# CUDA is forced off for the whole export. This venv installs CPU torch and the
# stock `tensorflow` wheel, which is GPU-enabled: on a machine that has a CUDA
# driver but not the CUDA runtime libraries -- exactly what this venv is --
# TensorFlow's grappler pass aborts the conversion with
#
#     RuntimeError: Bad StatusOr access: INTERNAL: CUDA Runtime error:
#     Error loading CUDA libraries. GPU will not be used.
#
# It reads like a missing-driver problem and is not: export only runs a single
# forward trace and never wanted the GPU. Do not "fix" this by installing CUDA
# into the export venv -- that is what setup-export deliberately avoids.
export:
	@if [ -z "$(WEIGHTS)" ]; then \
		echo "usage: make export WEIGHTS=~/ecosort-runs/<run>/weights/best.pt VERSION=0.1.0" >&2; \
		exit 1; \
	fi
	CUDA_VISIBLE_DEVICES="" $(PY_EXPORT) ai/scripts/10_export_litert.py "$(WEIGHTS)" --version "$(VERSION)"
	CUDA_VISIBLE_DEVICES="" $(PY_EXPORT) ai/scripts/11_gen_labels_txt.py --version "$(VERSION)"
	CUDA_VISIBLE_DEVICES="" $(PY_EXPORT) ai/scripts/11_gen_labels_txt.py --verify-all

# ---------------------------------------------------------------- checks

check:
	cd ai && $(PY_TRAIN) -m pytest
	$(PY_TRAIN) ai/scripts/11_gen_labels_txt.py --verify-all

clean-runs:
	@echo "This deletes every training output under $(HOME)/ecosort-runs."
	@read -p "Are you sure? [y/N] " ans && [ "$$ans" = "y" ]
	rm -rf $(HOME)/ecosort-runs/*

"""Reusable logic for the EcoSort AI side.

Convention: everything under scripts/ is argparse plus a call. The real logic
lives here, and notebooks only import from here. That way the same code runs
from the CLI and from a notebook, and we never get the classic "it works in the
notebook but not in the script" failure.
"""

__all__ = ["classes", "integrity", "merge", "paths", "sources"]

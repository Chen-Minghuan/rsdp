#!/usr/bin/env python3
"""在仓库根目录运行 python scripts/generate_product_import_template.py。

仅重新生成模板需要 Node 和 @oai/artifact-tool。优先使用 Codex 自带的
Node 环境，也可通过 RSDP_TEMPLATE_NODE_HOME 指向含 bin 和 node_modules
的目录。未找到时使用项目本地 Node 环境。管理端直接发布静态文件。
"""
import os
from pathlib import Path
import subprocess


def main():
    root = Path(__file__).resolve().parents[1]
    builder = root / "scripts/product_import_template/build.mjs"
    bundled = Path.home() / ".cache/codex-runtimes/codex-primary-runtime/dependencies/node"
    home = Path(os.environ.get("RSDP_TEMPLATE_NODE_HOME", bundled))
    node = home / "bin" / ("node.exe" if os.name == "nt" else "node")
    if node.is_file() and (home / "node_modules/@oai/artifact-tool").is_dir():
        # 从工具环境解析 ESM 包，避免在仓库里创建依赖或写入工具目录。
        subprocess.run([node, "--input-type=module", "-", root], cwd=home,
                       input=builder.read_bytes(), check=True)
    else:
        subprocess.run(["node", builder, root], cwd=root, check=True)


if __name__ == "__main__":
    main()

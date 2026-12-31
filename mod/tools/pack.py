"""基于本机已有的 SkyChorus 体验包更新模组和版本号，保留原测试资源与用户设置。"""
import json
import re
import sys
import zipfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
version = re.search(r"^version = '([^']+)'", (root / "build.gradle").read_text(encoding="utf-8"), re.M)[1]
jar = root / "build" / "libs" / f"skychorus-{version}.jar"
release = re.split("[-+]", version)[0]
out = root / "build" / "pack" / f"SkyChorus-体验包-{release}.mrpack"
if len(sys.argv) != 2:
    raise SystemExit("用法：python tools/pack.py <上一版的本地体验包.mrpack>")
template = Path(sys.argv[1]).resolve()
if template == out.resolve() or not jar.is_file():
    raise SystemExit("需要不同版本的模板和已构建的本版 JAR")
out.parent.mkdir(parents=True, exist_ok=True)
temp = out.with_suffix(".mrpack.part")
with zipfile.ZipFile(template) as old:
    index = json.loads(old.read("modrinth.index.json"))
    mods = [n for n in old.namelist() if n.startswith("overrides/mods/skychorus-") and n.endswith(".jar")]
    if len(mods) != 1 or index["dependencies"].get("minecraft") != "1.21.1":
        raise SystemExit("模板需要包含唯一一份 SkyChorus，且游戏版本必须为 1.21.1")
    index["versionId"] = release
    with zipfile.ZipFile(temp, "w", zipfile.ZIP_DEFLATED) as new:
        for name in old.namelist():
            if name == "modrinth.index.json":
                new.writestr(name, json.dumps(index, ensure_ascii=False, indent=2))
            elif name == mods[0]:
                new.write(jar, f"overrides/mods/{jar.name}")
            else:
                new.writestr(name, old.read(name))
with zipfile.ZipFile(temp) as check:
    if check.testzip() or check.read(f"overrides/mods/{jar.name}") != jar.read_bytes():
        raise SystemExit("体验包校验失败")
temp.replace(out)
print(out)

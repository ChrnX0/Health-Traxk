#!/usr/bin/env bash
set -euo pipefail
shopt -s nullglob

project_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
asset_dir="$project_root/app/build/generated/bandapps/bandapps"
mkdir -p "$asset_dir"

node --test "$project_root"/bandapp/shared/test/*.test.mjs >&2

for band_app in nav qr traxk tv; do
    (
        cd "$project_root/bandapp/$band_app"
        npm ci --ignore-scripts --no-audit --no-fund
        # The CLI loads an emulator even for builds. Use its exported build API directly.
        node -e '
            const { VelaUxBuilder, CompileMode } = require("aiot-toolkit");
            new VelaUxBuilder().build(process.cwd(), { mode: CompileMode.DEVELOPMENT })
                .catch(error => { console.error(error); process.exitCode = 1; });
        '
        packages=(dist/*.rpk)
        if (( ${#packages[@]} != 1 )) || [[ ! -s "${packages[0]:-}" ]]; then
            printf 'Expected one non-empty RPK in bandapp/%s/dist\n' "$band_app" >&2
            exit 1
        fi
        tests=(test/*.test.mjs)
        if (( ${#tests[@]} )); then
            node --test "${tests[@]}" >&2
        fi
        cp -- "${packages[0]}" "$asset_dir/omb-$band_app.rpk"
    )
done

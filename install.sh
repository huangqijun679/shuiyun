#!/bin/sh
# 编译并安装「听屿」到 ~/.local（不需要 root）
set -e
cd "$(dirname "$0")"
cargo build --release
APPS="$HOME/.local/share/applications"
install -Dm755 target/release/shuiyun "$HOME/.local/bin/shuiyun"
install -Dm644 data/io.github.shuiyun.desktop "$APPS/io.github.shuiyun.desktop"
for n in 48 64 128 256 512; do
  install -Dm644 "data/icons/png/io.github.shuiyun-$n.png" "$HOME/.local/share/icons/hicolor/${n}x${n}/apps/io.github.shuiyun.png"
done
# 旧的 SVG 图标（已换成位图）
rm -f "$HOME/.local/share/icons/hicolor/scalable/apps/io.github.shuiyun.svg"
sed -i "s|^Exec=.*|Exec=$HOME/.local/bin/shuiyun|" "$APPS/io.github.shuiyun.desktop"
# 改名前的旧版本（QQ 音乐 (Rust)）
rm -f "$HOME/.local/bin/qqmusic-rust" "$APPS/io.github.qqmusic_rust.desktop"
update-desktop-database "$APPS" 2>/dev/null || true
gtk-update-icon-cache -f -t "$HOME/.local/share/icons/hicolor" 2>/dev/null || true
echo "已安装：$HOME/.local/bin/shuiyun"

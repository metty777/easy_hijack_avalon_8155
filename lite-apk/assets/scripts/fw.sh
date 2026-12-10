#!/system/bin/sh
# Avalon 精简版 · 关闭防火墙（本脚本由助手写入，工程模式控制台以 uid1000 执行）
# 机制：setprop vendor.sviptables.clear 0 -> 1 触发 init 的 firewall_clear（值不变 init 不触发，故先 0 后 1）
# 输出：/sdcard/c2d/fw_result = HTTP 码（204/200/301/302 = 已放行；000/空 = 未通）
D=/sdcard/c2d
mkdir -p "$D" 2>/dev/null
chmod 777 "$D" 2>/dev/null
rm -f "$D/fw_result"

setprop vendor.sviptables.clear 0 2>/dev/null
setprop vendor.sviptables.clear 1 2>/dev/null
sleep 1

C=""
if command -v curl >/dev/null 2>&1; then
    C=$(curl -m 4 -s -o /dev/null -w '%{http_code}' http://connect.rom.miui.com/generate_204 2>/dev/null)
    case "$C" in
        204) ;;
        *) C=$(curl -m 4 -s -o /dev/null -w '%{http_code}' http://www.baidu.com/ 2>/dev/null) ;;
    esac
elif command -v nc >/dev/null 2>&1; then
    if nc -w 4 www.baidu.com 80 </dev/null >/dev/null 2>&1; then C=200; else C=000; fi
else
    C=000
fi

[ -z "$C" ] && C=000
echo "$C" > "$D/fw_result"
chmod 666 "$D/fw_result" 2>/dev/null
echo "FW_CODE=$C"

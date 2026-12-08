#!/system/bin/sh
# Run inside Termux on the Snapmaker 2.0 touchscreen:
#   /system/xbin/su -c "setprop service.adb.tcp.port 5555; stop adbd; start adbd"
/system/xbin/su -c "setprop service.adb.tcp.port 5555 && stop adbd && start adbd"
echo "Wi-Fi ADB enabled on port 5555. IP:"
ip addr show wlan0 | grep "inet "

#!/bin/sh
# Flatpak container entrypoint invoking the packaged JVM binary.
exec /app/opt/CloudStream-Desktop/bin/CloudStream-Desktop "$@"

#!/bin/bash
# The Android app's Steam Cloud rules (CloudSave.java) against a pretend cloud: needs only a JDK.
set -e; cd "$(dirname "$0")/.."; O="$(mktemp -d)"
javac --release 17 -d "$O" android/java/io/github/bittahbandit1/openhex/CloudSave.java tools/test/CloudSaveTest.java
java -cp "$O" io.github.bittahbandit1.openhex.CloudSaveTest; rm -rf "$O"

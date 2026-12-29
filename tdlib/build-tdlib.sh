#!/bin/bash
# usage: build_td.sh <commit>; safe to re-run, finished stages are skipped
set -eo pipefail
SHA=$1; W=$HOME/tdbuild; NDK=23.2.8568313; ABIS="arm64-v8a armeabi-v7a x86_64"
export CMAKE_BUILD_PARALLEL_LEVEL=10 DEBIAN_FRONTEND=noninteractive
mkdir -p $W; cd $W
say(){ echo "[$(date +%T)] $*"; }
say "apt"; apt-get update -qq; apt-get install -yqq default-jdk-headless g++ git gperf make cmake perl php-cli unzip wget >/dev/null
say "source + sdk in parallel"
( [ -d td/.git ] || git clone -q https://github.com/tdlib/td.git td; cd td; git checkout -q $SHA ) & P1=$!
( mkdir -p s; cd s; for f in check-environment fetch-sdk; do wget -qO $f.sh https://raw.githubusercontent.com/tdlib/td/$SHA/example/android/$f.sh; done
  [ -f ../sdk.ok ] || { rm -rf SDK; bash ./fetch-sdk.sh SDK $NDK; touch ../sdk.ok; } ) & P2=$!
wait $P1; say "source ready"; wait $P2; say "sdk ready"
cd td/example/android
if [ ! -f $W/ssl.ok ]; then
  rm -rf $W/openssl
  sed -e 's/for ABI in arm64-v8a armeabi-v7a x86_64 x86/for ABI in arm64-v8a armeabi-v7a x86_64/' -e 's/make -j4/make -j12/' build-openssl.sh > build-openssl-fast.sh
  bash ./build-openssl-fast.sh $W/s/SDK $NDK $W/openssl; touch $W/ssl.ok
fi
say "openssl ready"
bash ./build-tdlib.sh $W/s/SDK $NDK $W/openssl c++_static Java 23 "$ABIS"
say "ALL DONE"; ls -la tdlib/libs/*

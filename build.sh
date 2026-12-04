#!/usr/bin/env bash
# Builds the backend jar. Output: backend/target/bank-demo-1.0.0.jar
set -euo pipefail
cd "$(dirname "$0")"
mvn -B -f backend/pom.xml -DskipTests package
echo
echo "Built: backend/target/bank-demo-1.0.0.jar"
echo "Run it with:  ./run.sh --h2     (no MySQL)   or   ./run.sh   (MySQL)"

#! /bin/bash

#################################
# Deploys the bundled Open Measurement SDK to Maven Central as
# org.prebid:prebid-mobile-sdk-open-measurement. Run it only when the
# omsdk-android module gets a new OM SDK version, and before releasing the
# Prebid SDK version whose core POM depends on it.
#
# The OM SDK AAR is published as is, not repackaged as a JAR: its manifest
# (permissions) and consumer ProGuard rules must reach the apps.
# The version is omSdkVersion in the root build.gradle.
#################################

set -euo pipefail

function echoX() {
  echo -e "PREBID DEPLOY-LOG: $*"
}

####################################################
# USAGE
####################################################

usage(){ cat <<'EOF'
Usage:
  deployOpenMeasurement.sh

Deploys PrebidMobile/omsdk-android/omsdk-android-<omSdkVersion>.aar, where
omSdkVersion comes from the root build.gradle, and uploads it to the Central
Publisher Portal. Publish or drop the deployment on the portal afterwards.

Environment:
  GPG_KEYNAME  the key that signs the artifacts (required)
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    -h|--help) usage; exit 0 ;;
    *) echoX "Unknown arg: $1"; usage; exit 1 ;;
  esac
done

####################################################
# SCRIPT CONFIGURATION (VERSION, DEPLOY URL, PATH)
####################################################

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"

VERSION="$(sed -n 's/^[[:space:]]*omSdkVersion[[:space:]]*=[[:space:]]*"\([^"]*\)".*/\1/p' "$ROOT_DIR/build.gradle")"
if ! [[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echoX "ERROR: can't read omSdkVersion from $ROOT_DIR/build.gradle (found '$VERSION')"
  exit 1
fi

AAR="$ROOT_DIR/PrebidMobile/omsdk-android/omsdk-android-${VERSION}.aar"
if [[ ! -f "$AAR" ]]; then
  echoX "ERROR: $AAR not found"
  exit 1
fi

NAMESPACE="org.prebid"
DEPLOY_URL="https://ossrh-staging-api.central.sonatype.com/service/local/staging/deploy/maven2/"
REPO_ID="central"

POM_TEMPLATE="$SCRIPT_DIR/PrebidMobile-open-measurement-pom.xml"
STUB_JAR="$SCRIPT_DIR/stub.jar"
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

####################################################
# HELPER FUNCTIONS
####################################################

# -------------------------------------------------
# Deploy POM and artifacts to Maven via DEPLOY_URL
#
# mavenDeploy [pom_path] [artifact_path] [sources_path] [javadoc_path]
# -------------------------------------------------
function mavenDeploy () {
  local POM="$1" FILE="$2" SOURCE="$3" JDOC="$4"

  MAVEN_GPG_PASSPHRASE="$GPG_PASSPHRASE" mvn -B gpg:sign-and-deploy-file \
    -DrepositoryId="${REPO_ID}" \
    -Durl="${DEPLOY_URL}" \
    -DpomFile="${POM}" \
    -Dfile="${FILE}" \
    -Dsources="${SOURCE}" \
    -Djavadoc="${JDOC}" \
    -Dgpg.keyname="${GPG_KEYNAME}" \
    -Dgpg.executable=gpg \
    -Dgpg.homedir="$HOME/.gnupg" \
    "-DgpgArguments=--pinentry-mode loopback"
}

# -------------------------------------------------
# Reading the creds for the Maven Central from the ~/.m2/settings.xml
#
# load_maven_central_creds [serverId] [settingsPath]
# -------------------------------------------------
function load_maven_central_creds() {
  local SERVER_ID="${1:-central}"
  local SETTINGS_PATH="${2:-$HOME/.m2/settings.xml}"

  if [[ -n "${CENTRAL_USERNAME:-}" && -n "${CENTRAL_PASSWORD:-}" ]]; then
    return 0
  fi

  if [[ ! -f "$SETTINGS_PATH" ]]; then
    echoX "Maven Central settings not found: $SETTINGS_PATH" >&2
    return 2
  fi

  local EXPORTS;

  EXPORTS="$(
    python3 - "$SERVER_ID" "$SETTINGS_PATH" <<'PY'
import sys, os, xml.etree.ElementTree as ET, shlex
sid = sys.argv[1]
path = os.path.expanduser(sys.argv[2])

def warn(msg):
    sys.stderr.write(f"PREBID DEPLOY-LOG: {msg}\n")
    sys.stderr.flush()

try:
    tree = ET.parse(path)
except Exception as e:
    warn(f"Cannot read Maven Central settings at {path}: {e}")
    sys.exit(2)

root = tree.getroot()

for el in root.iter():
    if '}' in el.tag:
        el.tag = el.tag.split('}', 1)[1]

def text(elem, name):
    x = elem.find(name)
    return (x.text or '').strip() if x is not None else ''

servers = root.findall(".//servers/server")
matches = [s for s in servers if text(s, "id") == sid]

if not matches:
    warn(f'Server id "{sid}" not found in {path}')
    sys.exit(3)
if len(matches) > 1:
    warn(f'Multiple <server> entries with id "{sid}" found; using the first')

srv = matches[0]
user = text(srv, "username")
pwd  = text(srv, "password")

if not user:
    warn(f'Username empty for server id "{sid}"')
    sys.exit(4)
if not pwd:
    warn(f'Password empty for server id "{sid}"')
    sys.exit(5)

print("export CENTRAL_USERNAME=" + shlex.quote(user))
print("export CENTRAL_PASSWORD=" + shlex.quote(pwd))

PY
  )" || return $?

  eval "$EXPORTS"
}

# -------------------------------------------------
# Move the uploaded artifacts to the Central Publisher Portal
#
# finalizeUploadToPortal
# -------------------------------------------------
function finalizeUploadToPortal() {
  echoX "Finalizing upload to Central Publisher Portal (namespace: ${NAMESPACE})"

  load_maven_central_creds
  : "${CENTRAL_USERNAME:?CENTRAL_USERNAME not set}" "${CENTRAL_PASSWORD:?CENTRAL_PASSWORD not set}"

  local TOKEN
  TOKEN=$(printf "%s:%s" "$CENTRAL_USERNAME" "$CENTRAL_PASSWORD" | base64 | tr -d '\n')

  # curl reads the header from stdin (-H @-, curl 7.55+), so the token stays out of its command line, which other
  # processes can read. printf is a shell builtin, so it doesn't show up there either.
  printf 'Authorization: Bearer %s\n' "$TOKEN" | curl -sSf -X POST \
    "https://ossrh-staging-api.central.sonatype.com/manual/upload/defaultRepository/${NAMESPACE}?publishing_type=user_managed" \
    -H @- \
    -H "Content-Length: 0"
}

# -------------------------------------------------
# Read the passphrase of the key that signs the artifacts
#
# setupGPG
# -------------------------------------------------
GPG_PASSPHRASE=""

function setupGPG() {
  if [[ -z "${GPG_KEYNAME:-}" ]]; then
    echoX "GPG_KEYNAME env var is not set. Take the 'sec xxxxxxx/GPG_KEYNAME' from the found keys below:" >&2
    gpg --list-secret-keys --keyid-format=long
    return 2
  fi

  read -r -s -p "GPG passphrase for '${GPG_KEYNAME}': " GPG_PASSPHRASE
  echo

  export GPG_TTY=${GPG_TTY:-$(tty || true)}
}

####################################################
# DEPLOYMENT
####################################################

echoX "Deploying prebid-mobile-sdk-open-measurement ${VERSION} from ${AAR}"

POM="$WORK_DIR/pom.xml"
sed "s|<version>\${revision}</version>|<version>${VERSION}</version>|" "$POM_TEMPLATE" > "$POM"

setupGPG

mavenDeploy "$POM" "$AAR" "$STUB_JAR" "$STUB_JAR"

unset GPG_PASSPHRASE

finalizeUploadToPortal

echoX "Release uploaded to Central Portal as VALIDATED"
echoX "Open: https://central.sonatype.com/publishing/deployments to publish/drop"

echoX "End Script"

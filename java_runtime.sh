#!/usr/bin/env bash

source "$(dirname "${BASH_SOURCE[0]}")/backend/src/main/resources/java-lts.properties" || return 1

orchard_java_is_supported() {
	local java_home="$1" version
	local release_pattern='(^|[[:cntrl:]])(openjdk|java) version "([0-9]+)([.][0-9]+)*([+][0-9]+)?"'
	[[ -x "$java_home/bin/java" && -x "$java_home/bin/javac" ]] || return 1
	version="$("$java_home/bin/java" -version 2>&1)" || return 1
	[[ "$version" =~ $release_pattern && "${BASH_REMATCH[3]}" == "$ORCHARD_JAVA_LTS_MAJOR" ]]
}

orchard_use_java_home() {
	local java_home="$1"
	orchard_java_is_supported "$java_home" || return 1
	JAVA_HOME="$(cd "$java_home" && pwd -P)" || return 1
	export JAVA_HOME
	export PATH="$JAVA_HOME/bin:$PATH"
}

orchard_sdkman_java_selection() {
	local candidate="${ORCHARD_JAVA_CANDIDATE:-$ORCHARD_JAVA_LTS_CANDIDATE}"
	if [[ ! "$candidate" =~ ^${ORCHARD_JAVA_LTS_MAJOR}[.+-][[:alnum:].+-]+$ || "$candidate" == *-ea* ]]; then
		printf 'ORCHARD_JAVA_CANDIDATE must be an exact SDKMAN identifier for JDK %s LTS.\n' "$ORCHARD_JAVA_LTS_MAJOR" >&2
		return 1
	fi
	printf '%s\n' "$candidate"
}

orchard_source_sdkman() {
	local restore_nounset=0
	local result=0
	if [[ $- == *u* ]]; then
		restore_nounset=1
		set +u
	fi
	source "$SDKMAN_DIR/bin/sdkman-init.sh" || result=$?
	if [[ "$restore_nounset" -eq 1 ]]; then
		set -u
	fi
	return "$result"
}

orchard_activate_java() {
	local sdkman_java="${SDKMAN_CANDIDATES_DIR:-${SDKMAN_DIR:-$HOME/.sdkman}/candidates}/java"
	local java_home candidate properties
	if [[ -n "${ORCHARD_JAVA_CANDIDATE:-}" ]]; then
		candidate="$(orchard_sdkman_java_selection)" || return 1
		orchard_use_java_home "$sdkman_java/$candidate"
		return
	fi
	if [[ -n "${JAVA_HOME:-}" ]] && orchard_use_java_home "$JAVA_HOME"; then
		return 0
	fi
	for java_home in "$sdkman_java/current" "$sdkman_java/$ORCHARD_JAVA_LTS_CANDIDATE" "$sdkman_java"/"$ORCHARD_JAVA_LTS_MAJOR"* /usr/lib/jvm/java-*; do
		if orchard_use_java_home "$java_home"; then
			return 0
		fi
	done
	if [[ "$(uname -s)" == Darwin && -x /usr/libexec/java_home ]] &&
		java_home="$(/usr/libexec/java_home -F -v "$ORCHARD_JAVA_LTS_MAJOR" 2>/dev/null)" &&
		orchard_use_java_home "$java_home"; then
		return 0
	fi
	if command -v java >/dev/null 2>&1 && properties="$(java -XshowSettings:properties -version 2>&1)"; then
		java_home="$(sed -n 's/^[[:space:]]*java\.home = //p' <<< "$properties")"
		if [[ -n "$java_home" ]] && orchard_use_java_home "$java_home"; then
			return 0
		fi
	fi
	return 1
}

orchard_install_java() {
	local candidate answer
	candidate="$(orchard_sdkman_java_selection)" || return 1
	if orchard_activate_java; then
		return 0
	fi

	printf 'JDK %s LTS is required. Install SDKMAN if needed and Java %s for this account? [y/N] ' \
		"$ORCHARD_JAVA_LTS_MAJOR" "$candidate" >&2
	if ! read -r answer || [[ "$answer" != y && "$answer" != Y && "$answer" != yes && "$answer" != YES ]]; then
		printf '\nJava installation not approved. Install JDK %s LTS and rerun setup.\n' "$ORCHARD_JAVA_LTS_MAJOR" >&2
		return 1
	fi
	for command in curl zip unzip; do
		if ! command -v "$command" >/dev/null 2>&1; then
			echo "SDKMAN requires $command. Install the native prerequisites and retry." >&2
			return 1
		fi
	done

	export SDKMAN_DIR="${SDKMAN_DIR:-$HOME/.sdkman}"
	if [[ ! -s "$SDKMAN_DIR/bin/sdkman-init.sh" ]]; then
		local installer
		installer="$(mktemp)" || return 1
		if ! curl --fail --silent --show-error --location \
			"https://get.sdkman.io?ci=true&rcupdate=false" --output "$installer" || ! bash "$installer"; then
			rm -f "$installer"
			echo "Unable to install SDKMAN." >&2
			return 1
		fi
		rm -f "$installer"
	fi

	if ! orchard_source_sdkman || ! sdkman_auto_answer=false sdk install java "$candidate" <<< n; then
		printf 'Unable to install SDKMAN Java candidate %s.\n' "$candidate" >&2
		return 1
	fi
	if ! orchard_use_java_home "$SDKMAN_CANDIDATES_DIR/java/$candidate"; then
		printf 'SDKMAN Java candidate %s is not a usable JDK %s LTS.\n' "$candidate" "$ORCHARD_JAVA_LTS_MAJOR" >&2
		return 1
	fi
}
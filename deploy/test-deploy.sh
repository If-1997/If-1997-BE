#!/usr/bin/env bash
# 실제 Docker·네트워크·DB 없이 임시 배포 디렉터리에서만 검증한다.
set -euo pipefail
source_dir="$(cd "$(dirname "$0")" && pwd)"
root="$(mktemp -d)"
trap 'rm -rf "$root"' EXIT
mkdir "$root/bin"
export PATH="$root/bin:$PATH"
cat > "$root/bin/fake" <<'MOCK'
#!/usr/bin/env bash
set -eu
case "$(basename "$0")" in
    flock) exit 0 ;;
    curl)
        while [ "$1" != -o ]; do shift; done
        if [ "$FAIL" = download ] && [[ "$2" == *datasource.yml.new ]]; then exit 22; fi
        echo new > "$2" ;;
    docker)
        case "$*" in
            "image inspect"*) exit 1 ;;
            "pull"*) [ "$FAIL" != pull ] ;;
            *" exec "*) [ "$FAIL" != dump ] && echo dump || exit 1 ;;
            *"--force-recreate"*"prometheus grafana")
                cat monitoring/prometheus/prometheus.yml >> monitor-calls
                if [ "$FAIL" = monitor ] && grep -q "^BE_TAG=$TAG" .env; then exit 1; fi ;;
            *" up "*)
                if [ "$FAIL" = start ] && grep -q "^${SERVICE}_TAG=$TAG" .env; then exit 1; fi
                echo started >> calls ;;
        esac ;;
    sed)
        if [ "$1" = -i ] && [ "$(uname)" = Darwin ]; then
            shift
            exec /usr/bin/sed -i '' "$@"
        fi
        exec /usr/bin/sed "$@" ;;
    mv)
        if [ "$FAIL" = replace ] && [[ "$1" == *datasource.yml.new ]]; then exit 1; fi
        exec /bin/mv "$@" ;;
esac
MOCK
chmod +x "$root/bin/fake"
for tool in curl docker flock sed mv; do ln -s fake "$root/bin/$tool"; done
export TAG=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
files=(monitoring/prometheus/prometheus.yml monitoring/grafana/provisioning/datasources/datasource.yml
       monitoring/grafana/provisioning/dashboards/dashboard.yml monitoring/grafana/dashboards/if1997.json)

check_deploy() (
    export FAIL="$1" SERVICE="$2"
    mkdir "$root/$1-$2-$3"
    cd "$root/$1-$2-$3"
    cp "$source_dir/deploy.sh" .
    echo old > docker-compose.prod.yml
    printf 'FE_TAG=old\nBE_TAG=old\n' > .env
    if [ "$3" = existing ]; then
        for f in "${files[@]}"; do mkdir -p "$(dirname "$f")"; echo old > "$f"; done
    fi
    result=0
    bash deploy.sh "$(echo "$SERVICE" | tr '[:upper:]' '[:lower:]')" "$TAG" > log 2>&1 || result=$?
    expected=old
    if [ "$FAIL" = none ]; then
        [ "$result" = 0 ]
        grep -qx "${SERVICE}_TAG=$TAG" .env
        if [ "$SERVICE" = BE ]; then expected=new; fi
    else
        [ "$result" != 0 ]
        grep -qx "${SERVICE}_TAG=old" .env
    fi
    if [ "$SERVICE" = FE ]; then
        [ ! -e monitor-calls ]
    elif [ "$FAIL" = start ] || [ "$FAIL" = monitor ]; then
        if [ "$3" = first ]; then
            [ "$(cat monitor-calls)" = new ]
        else
            [ "$(cat monitor-calls)" = "$(printf 'new\nold')" ]
        fi
    elif [ "$FAIL" = none ]; then
        [ "$(cat monitor-calls)" = new ]
    else
        [ ! -e monitor-calls ]
    fi
    if [ "$FAIL" = start ] || [ "$FAIL" = monitor ] || [ "$FAIL" = none ]; then
        [ "$(cat calls)" = started ]
    else
        [ ! -e calls ]
    fi
    grep -qx "$expected" docker-compose.prod.yml
    for f in "${files[@]}"; do
        if [ "$3" = first ] && [ "$expected" = old ]; then [ ! -e "$f" ]; else grep -qx "$expected" "$f"; fi
    done
    echo "PASS $SERVICE $FAIL $3"
)

for failure in download pull dump replace monitor start none; do check_deploy "$failure" BE existing; done
check_deploy start BE first
check_deploy replace BE first
check_deploy none BE first
check_deploy start FE existing
check_deploy none FE existing

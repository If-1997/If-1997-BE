#!/usr/bin/env bash
# 서버에서 컨테이너 하나를 새 이미지로 바꾼다. GitHub Actions가 AWS Systems Manager로 실행한다.
# 정상으로 뜨지 않으면 이전 이미지로 되돌리고 실패로 끝난다.
# 사용법: deploy.sh be|fe <main의 커밋 번호 40자>
# 출력은 공개된 Actions 로그에 남으므로 .env 값이나 앱 로그를 출력하지 않는다.
set -euo pipefail
umask 077

service="${1:-}"
tag="${2:-}"
case "$service" in
    be) container=app key=BE_TAG image=ghcr.io/if-1997/if-1997-be ;;
    fe) container=web key=FE_TAG image=ghcr.io/if-1997/if-1997-fe ;;
    *) echo "deploy: be 또는 fe를 지정하세요."; exit 2 ;;
esac
if ! [[ "$tag" =~ ^[0-9a-f]{40}$ ]]; then
    echo "deploy: 커밋 번호 40자를 지정하세요."
    exit 2
fi

cd "$(dirname "$0")"
file=docker-compose.prod.yml
compose() { docker compose --progress quiet -f "$file" "$@"; }

# 두 저장소를 잇달아 합쳐도 하나씩 배포한다.
exec 9> .deploy.lock
flock 9

old="$(sed -n "s/^$key=//p" .env)"
if [ -z "$old" ]; then
    echo "deploy: .env에 $key가 없습니다."
    exit 1
fi

# 이미지와 DB 백업까지 준비하기 전에는 기존 Compose·모니터링 파일을 교체하지 않는다.
files=("$file")
if [ "$service" = be ]; then
    files+=(
        monitoring/prometheus/prometheus.yml
        monitoring/grafana/provisioning/datasources/datasource.yml
        monitoring/grafana/provisioning/dashboards/dashboard.yml
        monitoring/grafana/dashboards/if1997.json
    )
    for f in "${files[@]}"; do
        mkdir -p "$(dirname "$f")"
        curl -fsSL --retry 3 "https://raw.githubusercontent.com/If-1997/If-1997-BE/$tag/$f" -o "$f.new"
        test -s "$f.new"
        if [ "$f" != "$file" ]; then
            # 컨테이너 안의 비루트 계정이 공개 설정 파일을 읽을 수 있어야 한다.
            chmod 644 "$f.new"
            chmod 755 "$(dirname "$f")"
        fi
    done
    chmod 755 monitoring monitoring/grafana monitoring/grafana/provisioning
    docker compose -f "$file.new" config -q
else
    cp -p "$file" "$file.new"
fi
docker image inspect "$image:$tag" > /dev/null 2>&1 || docker pull -q "$image:$tag"

if [ "$service" = be ]; then
    mkdir -p backups
    backup="backups/$(date +%Y%m%d-%H%M%S).dump"
    compose exec -T postgres sh -c 'pg_dump -Fc -U "$POSTGRES_USER" "$POSTGRES_DB"' > "$backup.part"
    mv "$backup.part" "$backup"
    ls -1t backups/*.dump | tail -n +8 | xargs -r rm --
    echo "deploy: DB를 백업했습니다."
fi

start() {
    sed -i "s/^$key=.*/$key=$1/" .env || return 1
    # 파일 단위 마운트는 mv 뒤에도 이전 파일을 읽으므로 배포와 복구 모두 다시 연결한다.
    if [ "$monitoring_changed" = 1 ] && [ -f monitoring/prometheus/prometheus.yml ]; then
        compose up -d --no-deps --force-recreate --wait --wait-timeout 240 prometheus grafana || return 1
    fi
    compose up -d --wait --wait-timeout 240
}

# 첫 교체 이후 오류와 중단 신호도 처리한다. 첫 배포에 없던 파일은 복구 시에만 제거한다.
installed=0
starting=0
rollback() {
    trap - EXIT INT TERM
    set +e
    failed=0
    while [ "$installed" -gt 0 ]; do
        installed=$((installed - 1))
        f="${files[$installed]}"
        if [ -f "$f.old" ]; then
            mv "$f.old" "$f" || failed=1
        else
            rm -f "$f" || failed=1
        fi
    done
    if [ "$starting" = 1 ]; then
        start "$old" || failed=1
    fi
    if [ "$failed" = 0 ]; then
        echo "deploy: 교체에 실패해 이전 설정으로 되돌렸습니다."
    else
        echo "deploy: 복구에 실패했습니다. 서버에서 설정과 이미지 태그를 확인하세요." >&2
    fi
    exit 1
}

monitoring_changed=0
for f in "${files[@]}"; do
    if [ "$f" != "$file" ] && ! cmp -s "$f" "$f.new"; then
        monitoring_changed=1
    fi
    if [ -f "$f" ]; then
        cp -p "$f" "$f.old"
        if [ "$f" != "$file" ]; then chmod 644 "$f.old"; fi
    elif [ -e "$f" ]; then
        echo "deploy: 설정 경로가 파일이 아닙니다: $f" >&2
        exit 1
    else
        rm -f "$f.old"
    fi
done
trap rollback EXIT
trap 'exit 1' INT TERM
for f in "${files[@]}"; do
    installed=$((installed + 1))
    mv "$f.new" "$f"
done
echo "deploy: $container 를 $old 에서 $tag 로 바꿉니다."
starting=1
start "$tag"
trap - EXIT INT TERM
for f in "${files[@]}"; do
    rm -f "$f.old"
done

# 디스크가 차지 않게 지금과 직전 버전만 남긴다.
docker image ls "$image" --format '{{.Repository}}:{{.Tag}}' \
    | { grep -vxF -e "$image:$tag" -e "$image:$old" || true; } \
    | xargs -r docker image rm > /dev/null 2>&1 || true
echo "deploy: 배포를 마쳤습니다."

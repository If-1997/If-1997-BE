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

# 실행 중인 서비스를 건드리기 전에 새 파일과 이미지를 모두 준비한다.
cp "$file" "$file.old"
cp "$file" "$file.new"
monitoring_files=()
# 위의 umask 077 때문에 monitoring/ 아래는 ubuntu만 읽을 수 있게 만들어진다. prometheus(nobody)와
# grafana(uid 472) 컨테이너는 다른 사용자로 돌아서, 그대로 두면 바인드 마운트한 설정을 못 읽는다
# (prometheus는 permission denied로 재시작만 반복하고, grafana는 프로비저닝이 비어 있게 된다).
# 이 폴더에는 비밀값이 없으므로 읽기 권한만 연다. .env와 백업은 그대로 077이다.
open_monitoring() {
    if [ -d monitoring ]; then
        chmod -R a+rX monitoring
    fi
}
if [ "$service" = be ]; then
    curl -fsSL --retry 3 "https://raw.githubusercontent.com/If-1997/If-1997-BE/$tag/$file" -o "$file.new"
    docker compose -f "$file.new" config -q

    # docker-compose.prod.yml이 참조하는 monitoring/ 설정도 같은 커밋 기준으로 받는다. 안 받으면
    # 바인드 마운트 원본 파일이 없어 Docker가 빈 디렉터리로 대신 만들고, prometheus/grafana가
    # 그 디렉터리를 설정 파일로 읽으려다 기동에 실패해 start()가 실패 → 롤백된다(모듈 15, 이슈 #106).
    # compose 파일과 똑같이 .old로 백업해 뒀다가 롤백할 때 같이 되돌린다 — 안 그러면 롤백 뒤에도
    # compose 파일과 바인드 마운트 대상의 커밋 기준이 서로 어긋난다(리뷰에서 지적됨). 서버에 아직
    # 없던 파일(첫 배포)은 되돌릴 "이전 버전"이 없으므로 그냥 지운다.
    monitoring_files=(
        monitoring/prometheus/prometheus.yml
        monitoring/grafana/provisioning/datasources/datasource.yml
        monitoring/grafana/provisioning/dashboards/dashboard.yml
        monitoring/grafana/dashboards/if1997.json
    )
    for f in "${monitoring_files[@]}"; do
        mkdir -p "$(dirname "$f")"
        if [ -f "$f" ]; then
            cp "$f" "$f.old"
        else
            rm -f "$f.old"
        fi
        curl -fsSL --retry 3 "https://raw.githubusercontent.com/If-1997/If-1997-BE/$tag/$f" -o "$f.new"
        mv "$f.new" "$f"
    done
    open_monitoring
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
    sed -i "s/^$key=.*/$key=$1/" .env \
        && compose up -d --wait --wait-timeout 240
}

mv "$file.new" "$file"
echo "deploy: $container 를 $old 에서 $tag 로 바꿉니다."
if ! start "$tag"; then
    echo "deploy: 새 버전이 정상으로 뜨지 않아 $old 로 되돌립니다."
    mv "$file.old" "$file"
    for f in "${monitoring_files[@]}"; do
        if [ -f "$f.old" ]; then
            mv "$f.old" "$f"
        else
            rm -f "$f"
        fi
    done
    open_monitoring
    if start "$old"; then
        echo "deploy: 되돌렸습니다. 원인은 서버에서 새 버전의 이미지를 실행해 확인하세요."
    else
        echo "deploy: 되돌리지 못했습니다. 서버에 접속해 확인하세요."
    fi
    exit 1
fi
rm -f "$file.old"
for f in "${monitoring_files[@]}"; do
    rm -f "$f.old"
done

# 디스크가 차지 않게 지금과 직전 버전만 남긴다.
docker image ls "$image" --format '{{.Repository}}:{{.Tag}}' \
    | { grep -vxF -e "$image:$tag" -e "$image:$old" || true; } \
    | xargs -r docker image rm > /dev/null 2>&1 || true
echo "deploy: 배포를 마쳤습니다."

# 위키 사용법 (WIKI_GUIDE)

> 공통 문서 · 최종 수정 2026-12-09
> FE·BE 레포에 **똑같은 내용**으로 둡니다.

## 1. 한눈에 보기

| 문서 | 원본 위치 | 수정 방법 | Wiki 반영 |
|---|---|---|---|
| 홈 (Home) | `docs/README.md` | PR로 수정 | `develop` 머지 시 자동 복사 |
| 기획 의도 | `docs/PROJECT_INTENT.md` | PR로 수정 (팀원 2명 확인) | `develop` 머지 시 자동 복사 |
| 협업 규칙 | `docs/CONVENTIONS.md` | PR로 수정 | `develop` 머지 시 자동 복사 |
| 위키 사용법 | `docs/WIKI_GUIDE.md` | PR로 수정 | `develop` 머지 시 자동 복사 |
| 일자별 기록 | Wiki `Devlog-YYYY-MM-DD` | PR 본문에 작성 → 머지 시 자동 기록 / Wiki에서 직접 작성도 가능 | – (Wiki가 원본) |

> **원칙: 규칙은 PR로 바꾸고, 기록은 자동으로 쌓는다.**
> `docs/`가 원본이고 Wiki는 사본입니다. Wiki의 규칙 문서를 고쳐도 `docs/`에는 반영되지 않습니다.

---

## 2. Wiki 페이지 구조
```
Home               ← docs/README.md
기획-의도           ← docs/PROJECT_INTENT.md
협업-규칙           ← docs/CONVENTIONS.md
위키-사용법         ← docs/WIKI_GUIDE.md
Devlog-2026-12-09  ← 그날 머지된 PR의 기록 + 직접 쓴 기록
Devlog-2026-12-10
...
```
- `docs/`에서 복사한 페이지 맨 위에는 다음 안내가 자동으로 붙습니다.
  > ⚠️ 이 페이지는 `docs/`에서 자동 생성됩니다. Wiki에서 수정하면 다음 동기화 때 사라집니다. 수정은 PR로 해주세요.
- FE와 BE는 **레포마다 각자의 Wiki**를 가집니다. 기록은 PR이 머지된 레포의 Devlog에 남습니다.

---

## 3. 처음 설정하는 순서
관리자 1명이 **FE 레포와 BE 레포에서 각각** 한 번씩 진행합니다.

**[1단계] Wiki 기능 켜기**
1. 저장소 `Settings` → `General` → `Features`로 이동
2. `Wikis` 체크
3. `Restrict editing to collaborators only` 체크 (외부인 편집 방지)

**[2단계] Wiki 저장소 만들기**
1. 저장소 상단 `Wiki` 탭 클릭
2. `Create the first page` 클릭
3. 내용은 아무거나 적고 `Save page`
   - 이 단계를 거쳐야 Wiki용 git 저장소(`저장소이름.wiki.git`)가 생깁니다.
   - 이 페이지는 첫 동기화 때 덮어써지므로 내용은 신경 쓰지 않아도 됩니다.

**[3단계] Action 권한 확인**
1. `Settings` → `Actions` → `General`의 `Workflow permissions`를 확인합니다.
2. 조직 설정 때문에 `Read and write permissions`가 회색으로 잠겨 있어도 괜찮습니다.
3. 각 워크플로 파일에 `permissions`를 직접 적어 필요한 권한만 줍니다.
   ```yaml
   # wiki-sync.yml, devlog-sync.yml
   permissions:
     contents: write      # Wiki에 push하기 위해 필요
   ```
4. 그래도 403 오류가 나면 [7단계](#7단계-실패했을-때)의 `WIKI_TOKEN` 방식을 씁니다.

**[4단계] 규칙 문서 만들기**
- 저장소에 `docs/README.md`, `docs/PROJECT_INTENT.md`, `docs/CONVENTIONS.md`, `docs/WIKI_GUIDE.md`를 만들어 PR로 `develop`에 머지합니다.

**[5단계] 동기화 Action 두 개 추가**
| 파일 | 실행 시점 | 하는 일 |
|---|---|---|
| `.github/workflows/wiki-sync.yml` | `develop`에 `docs/` 변경이 머지될 때, 수동 실행 | `docs/` → Wiki 복사, 파일 이름 변환, 링크 변환 |
| `.github/workflows/devlog-sync.yml` | PR이 `develop` 또는 `main`에 머지될 때 | PR 본문의 `설계 결정 / 트러블슈팅` 칸 → 그날의 Devlog 페이지에 추가 |

- 두 Action은 같은 동시 실행 그룹(`concurrency`)으로 묶어, Wiki에 동시에 push하다 충돌하지 않게 합니다.
- push 직전에 Wiki를 다시 받아오고, 충돌이 나면 한 번 더 시도합니다.

**[6단계] 첫 동기화 실행 및 확인**
1. `Actions` 탭 → `wiki-sync` → `Run workflow`로 수동 실행
2. Wiki 탭에서 `Home`, `기획-의도`, `협업-규칙`, `위키-사용법` 페이지가 생겼는지 확인
3. 테스트용 PR 본문의 `설계 결정 / 트러블슈팅` 칸에 한 줄 적고 `develop`에 머지
4. Wiki에 오늘 날짜 `Devlog-YYYY-MM-DD` 페이지가 생겼는지 확인
5. 칸을 비운 PR을 머지했을 때 아무것도 기록되지 않는지 확인

### 7단계. 실패했을 때
| 증상 | 확인할 것 |
|---|---|
| `Repository not found` | 2단계(첫 페이지 만들기)를 했는지 |
| `403` / 권한 오류 | 3단계의 `permissions` 설정. 그래도 안 되면 개인 액세스 토큰(classic, `repo` 권한)을 만들어 Secret `WIKI_TOKEN`으로 등록하고 Action이 이것을 쓰도록 변경 |
| Wiki 링크가 깨짐 | `docs/` 안에서 상대 경로 링크(`./PROJECT_INTENT.md`)를 썼는지 |
| Devlog가 안 쌓임 | PR 본문의 제목 줄이 템플릿과 똑같은지, 칸이 비어 있지 않은지 |

---

## 4. 규칙

### 4.1 Wiki에서 직접 수정해도 되는 것
| 페이지 | Wiki에서 직접 수정 |
|---|---|
| `Home`, `기획-의도`, `협업-규칙`, `위키-사용법` | ❌ 금지 (다음 동기화 때 덮어써짐) |
| `Devlog-*` | ✅ 가능 (내용 추가, 오타 수정) |

### 4.2 규칙 문서 수정
- `docs/` 파일을 고치는 PR을 올리고, 제목은 `docs: ...` 형식을 씁니다.
- 기획 의도(`PROJECT_INTENT.md`)를 바꾸는 PR은 AI 의도 검수의 기준이 바뀌는 일이므로 **팀원 2명 모두의 확인**을 받습니다.

### 4.3 공통 문서 수정 (FE·BE 동시)
`PROJECT_INTENT.md`, `CONVENTIONS.md`, `WIKI_GUIDE.md`는 FE와 BE 레포에 똑같이 있습니다. `README.md`는 레포별로 다릅니다.

1. 두 레포에 **같은 내용의 PR을 함께** 올립니다.
2. PR 본문에 상대 레포 PR 링크를 서로 적습니다. 예: `짝 PR: <조직>/if1997-fe#34`
3. 두 PR은 **같은 날 함께 머지**합니다. 한쪽만 머지된 상태로 두지 않습니다.
4. 공통 문서 맨 위의 `최종 수정` 날짜를 갱신합니다. 두 레포에서 날짜가 다르면 어긋난 것으로 봅니다.

### 4.4 일자별 기록 (Devlog)
- 기본은 PR 본문의 `📝 설계 결정 / 트러블슈팅 (있으면)` 칸에 쓰는 것입니다. 머지되면 자동으로 그날 Devlog 페이지에 추가됩니다.
- 칸이 비어 있거나 HTML 주석(`<!-- -->`)만 있으면 아무것도 기록되지 않습니다.
- **PR 템플릿의 이 제목 줄을 바꾸면 자동 기록이 멈춥니다.** 바꿀 때는 `devlog-sync.yml`도 함께 고칩니다.
- PR과 관계없는 기록(회의 결정, 밸런스 테스트 결과, 환경 문제 등)은 Wiki에서 그날의 `Devlog-YYYY-MM-DD` 페이지를 직접 만들거나 수정합니다.
- 자동 기록은 항상 페이지 맨 아래에 추가되므로 직접 쓴 내용과 섞이지 않습니다.
- FE·BE에 걸친 결정은 결정한 쪽 Devlog에 자세히 쓰고, 상대 레포 Devlog에는 링크 한 줄만 남깁니다.

### 4.5 언제 기록하나요
| 종류 | 기록 기준 |
|---|---|
| 설계 결정 | 선택지가 두 개 이상 있었고 그중 하나를 고른 경우 |
| 트러블슈팅 | 해결에 30분 이상 걸렸거나, 다른 팀원도 겪을 수 있는 문제 |

### 4.6 기록 형식
```markdown
### 설계 결정: <한 줄 제목>
- 배경: 왜 결정이 필요했나
- 선택지: A / B / C
- 결정: B
- 이유: 왜 B인가 (A, C를 고르지 않은 이유 포함)

### 트러블슈팅: <한 줄 제목>
- 증상: 무엇이 안 됐나 (에러 메시지)
- 원인: 왜 그랬나
- 해결: 어떻게 고쳤나
- 재발 방지: 다음에 같은 일이 없으려면
```
자동 기록에는 PR 링크, 작성자, 머지 시각이 함께 붙습니다.

### 4.7 Devlog 예시
```markdown
## Devlog 2026-12-09

### 설계 결정: 주봉·월봉 집계 위치
- 배경: 일봉으로 주봉·월봉을 만드는 계산을 어디서 할지 정해야 함
- 선택지: A. 서버가 집계해서 내려줌 / B. 클라이언트가 일봉으로 집계
- 결정: A
- 이유: 차트마다 값이 어긋나지 않게 하고, 클라이언트가 계산하지 않는 원칙(S1)을 지키기 위해
- 출처: PR #34 · @작성자 · 2026-12-09 15:20
```

---

## 5. 자주 묻는 질문
**Wiki에서 규칙 문서를 실수로 고쳤어요.**
다음 동기화 때 `docs/` 내용으로 덮어써집니다. 고치고 싶던 내용이 있었다면 PR로 `docs/`를 수정해 주세요.

**Devlog를 잘못 썼어요.**
Devlog는 Wiki에서 바로 수정해도 됩니다.

**docs를 고쳤는데 Wiki에 바로 안 보여요.**
`develop`에 머지된 뒤 `wiki-sync`가 실행됩니다. `Actions` 탭에서 실행 결과를 확인하고, 급하면 `Run workflow`로 수동 실행합니다.

# SunnyTech 프론트엔드 공통 구조

[작업 목록 #80](https://github.com/sunnytech-kr/SunnyTech/issues/80) · [Figma 내비게이션](https://www.figma.com/design/KCKfOqUtrT3LoXrro9FdBO/?node-id=62-444)

## 모바일 내비게이션

하단 탭은 다음 네 개를 왼쪽부터 순서대로 표시한다. 첫 진입 경로는 상품이다.

| 탭      | 기본 경로    | 같은 탭으로 표시할 화면                                       |
| ------- | ------------ | ------------------------------------------------------------- |
| 상품    | `/`          | 상품 검색, 발전소 상세, AI 분석, 시간별 실적, 투자 시뮬레이션 |
| 내 조각 | `/portfolio` | 첫 투자 안내, 보유 상품, 거래 내역                            |
| 배당    | `/dividends` | 배당 상태별 목록, 개인 정산 명세                              |
| 계정    | `/account`   | 로그인, 회원가입, 회원 정보, 예수금 입출금 내역               |

- Vue Router의 `meta.tab`에 각각 `products`, `portfolio`, `dividends`, `account`를 지정한다. 현재 경로에서 선택 상태를 읽고 Pinia에 중복 저장하지 않는다.
- 매수·환매 시트는 진입 화면의 탭을 유지한다. 거래 확인·완료 전용 화면에서는 탭을 숨긴다. 뒤로 가면 이전 화면의 검색 조건과 스크롤 위치를 복원한다.
- 공개 상품 탐색은 로그인 없이 제공한다. 인증이 필요한 화면에 진입하면 로그인으로 이동하고 성공 후 원래 내부 경로로 돌아간다.
- MobileLayout에서 상단바와 하단 탭을 한 번만 렌더링한다. 선택 탭에 aria-current를 적용한다. 360px와 390px에서 최소 44px 터치 영역, 하단 안전 영역과 고정 버튼의 겹침을 확인한다.
- 관리자 경로 `/admin`은 같은 앱 안에서 AdminLayout과 별도 사이드바를 사용한다. 관리자 화면은 지연 로딩하며 서버에서도 관리자 권한을 검사한다.

## 기술과 디렉터리

Vue 3, Vite, TypeScript, Composition API와 `<script setup lang="ts">`를 사용한다. Pinia에는 세션 등 화면 간 공유 상태만 둔다. 공통 디자인 값은 CSS 변수로 관리하고 컴포넌트 스타일에는 scoped CSS를 쓴다.

| frontend/src 경로 | 책임                                                                               |
| ----------------- | ---------------------------------------------------------------------------------- |
| app/              | 앱 초기화, 라우터, 세션 복구와 접근 제어                                           |
| layouts/          | MobileLayout, AdminLayout                                                          |
| pages/            | 경로별 화면 조립과 URL 상태                                                        |
| features/         | auth, plants, analysis, trade, portfolio, dividends, admin별 API·타입·상태·전용 UI |
| shared/           | ui, api, styles, assets, lib                                                       |

페이지는 기능을 조합하고 기능은 공통 모듈을 사용한다. 공통 모듈은 개별 화면에 의존하지 않는다. 같은 구조의 발전소 화면은 plantId로 재사용한다. 금융 수치는 서버 응답을 기준으로 하며 결측과 0을 구분한다.

## 실행과 검증

Node.js 22.12 이상과 npm을 사용한다. frontend에서 실행한다.

```sh
npm ci
npm run dev
```

Vite 개발 서버는 /api 요청을 기본 http://localhost:8080 으로 전달한다. 다른 백엔드는 API_PROXY_TARGET 환경 변수로 지정한다. 운영 서버는 /api를 Spring으로 보내고 나머지 앱 경로의 직접 접속은 index.html로 연결해야 한다.

```sh
npm run lint
npm run format:check
npm test
npm run build
npx playwright install --only-shell chromium
npm run test:e2e
```

build에 vue-tsc 검사가 포함된다. Playwright는 빌드된 앱을 4173 포트에서 실행하고 각 기능의 API 응답을 테스트 데이터로 대체한다. 실제 앱에서는 상품과 계정, 거래, 배당, 관리자 기능 모두 서버에 요청한다. 관리자 전용 목록은 `GET /api/v1/admin/plants`에서 발행 여부와 이름으로 조회한다.

## 모듈 의존 규칙

src 내부 경로는 @/ 별칭으로 참조한다. app은 라우터와 세션을 연결하고 layouts는 화면 공통 영역과 RouterView를 제공한다. pages는 features와 shared를, features는 shared를 사용할 수 있다. shared에서 pages나 features를 가져오지 않는다. 다른 기능의 내부 구현에 의존하는 대신 페이지에서 조합한다.

## API와 세션

기본 주소는 /api/v1이다. 별도 서버에 연결할 때는 빌드 환경에서 `VITE_API_BASE_URL`에 버전까지 포함한 주소를 설정한다. 쿠키를 허용하는 CORS와 SameSite 설정이 필요하다. `VITE_` 변수는 브라우저에 공개되므로 비밀키를 넣지 않는다.

shared/api/client의 api("/members/me")처럼 버전 이후의 경로를 전달한다. JSON 요청에 세션 쿠키를 포함하며 변경 요청마다 /csrf를 먼저 조회한다. 토큰과 회원 정보를 브라우저 저장소에 기록하지 않는다. ApiError의 kind, status, code로 처리하고 응답 형식은 기능별로 검증한다. 거래 응답이 끊기면 거래 내역부터 확인하고 자동으로 재전송하지 않는다.

세션은 계정과 보호 경로에 진입할 때 refresh()로 복원한다. logout()은 204 또는 이미 만료된 401에서 초기화한다. shared/format의 percent는 퍼센트 단위 값, kst는 Z 또는 오프셋이 있는 시각을 받는다.

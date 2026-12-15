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

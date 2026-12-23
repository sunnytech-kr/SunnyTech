# 상품 탐색 성능 재현

frontend에서 Node 24, npm ci, npx playwright install chromium, npm run build 순으로 준비한다. API 주소를 별도 지정하지 않고 npm run perf -- current 를 실행한다. 변경할 때마다 다시 빌드하고 current 대신 새 이름을 준다. --flow-only 옵션은 Lighthouse를 생략한다. 결과와 캡처는 test-results/perf/이름 아래에 생성되며 E2E 실행 시 삭제될 수 있다.

- Vite 배포 빌드를 루프백에서 제공한다. OpenAPI 예제 한 건, API마다 120ms 대기, 사진은 204로 기본 이미지 노출. 운영 서버·실제 사진·인증 지연은 측정하지 않는다.
- Playwright Chromium은 각 화면을 새 컨텍스트에서 360·390 × 812, DPR 2, 네트워크 제한 없이 3회 측정한다. 준비 시간은 첫 상품 링크, 분석 링크, 분석 근거 제목이 탐지될 때까지다. 전환은 상세 로딩 종료 후 클릭부터 분석 근거 제목 표시까지다. API는 사진을 포함한 /api/v1 리소스 수다. 전환에는 페이지 로드 지표를 적용하지 않는다.
- Lighthouse 12.8.2는 별도로 기본 모바일 시뮬레이션을 각 경로 3회 실행한다. 지표별 중앙값이며 Playwright와 측정 조건이 다르다. 작은 시간 차이는 반복 편차일 수 있다.

상세 페이지만 Lighthouse로 비교할 때는 `npm run perf -- selected --detail-only`를 쓴다. Playwright는 같은 흐름을 전체 실행한다.

[기준선](baseline.md) · [이미지 최적화](images.md) · [요청 최적화 및 최종 결과](requests.md)

import re

from fastapi import HTTPException
from pydantic import Field

from .forecast import Input


class Query(Input):
    query: str = Field(min_length=1, max_length=255)


REGIONS = {
    "서울": "SEOUL",
    "부산": "BUSAN",
    "대구": "DAEGU",
    "인천": "INCHEON",
    "광주": "GWANGJU",
    "대전": "DAEJEON",
    "울산": "ULSAN",
    "세종": "SEJONG",
    "경기": "GYEONGGI",
    "강원": "GANGWON",
    "충북": "CHUNGBUK",
    "충남": "CHUNGNAM",
    "전북": "JEONBUK",
    "전남": "JEONNAM",
    "경북": "GYEONGBUK",
    "경남": "GYEONGNAM",
    "제주": "JEJU",
    "충청북도": "CHUNGBUK",
    "충청남도": "CHUNGNAM",
    "전라북도": "JEONBUK",
    "전라남도": "JEONNAM",
    "경상북도": "GYEONGBUK",
    "경상남도": "GYEONGNAM",
}
REGIONS.update({code: code for code in set(REGIONS.values())})
REGION = "|".join(sorted(REGIONS, key=len, reverse=True))
RISK = {
    "저": "LOW",
    "중": "MEDIUM",
    "고": "HIGH",
    "낮": "LOW",
    "보통": "MEDIUM",
    "높": "HIGH",
}
SORT = {
    "이름": "NAME",
    "명칭": "NAME",
    "가격": "PRICE",
    "단가": "PRICE",
    "배당률": "DIVIDEND_YIELD",
    "배당수익률": "DIVIDEND_YIELD",
}
DIRECTION = {
    "오름차순": "ASC",
    "낮은순": "ASC",
    "저렴한순": "ASC",
    "싼순": "ASC",
    "내림차순": "DESC",
    "높은순": "DESC",
    "비싼순": "DESC",
    "가나다순": "ASC",
}


def unsupported():
    raise HTTPException(422, "UNSUPPORTED_SEARCH_CONDITION")


def search(req: Query):
    # Only recognized phrases are consumed. Never silently drop an unsupported restriction.
    remaining = re.sub(r"\s+", "", req.query.upper())
    if not remaining:
        unsupported()

    def extract(pattern):
        nonlocal remaining
        matches = list(re.finditer(pattern, remaining))
        if len(matches) > 1:
            unsupported()
        if matches:
            match = matches[0]
            remaining = remaining[: match.start()] + remaining[match.end() :]
            return match.group(1)
        return None

    region = extract(
        f"({REGION})(?:특별자치도|특별자치시|특별시|광역시|도|시)?(?:지역)?(?:에서|에|의)?"
    )
    level = extract(r"([저중고])위험(?:도)?")
    if not level:
        level = extract(r"(?:위험도?|리스크)(?:가|이)?(낮|높|보통)(?:은|인)?")
    minimum = extract(
        r"(?:예상)?(?:연간)?(?:배당수익률|배당률)(?:이|은)?([0-9]{1,6}(?:\.[0-9]+)?)%이상(?:인)?"
    )
    sort = extract(r"(?:예상)?(이름|명칭|가격|단가|배당률|배당수익률)(?:이|가)?")
    direction = extract("(" + "|".join(DIRECTION) + ")")
    remaining = re.sub(
        r"태양광|발전소|목록|찾아줘|보여줘|알려줘|검색|정렬|순으로|순|으로|조각|추천해줘",
        "",
        remaining,
    )
    if remaining or not any((region, level, minimum, sort, direction)):
        unsupported()
    if direction == "가나다순":
        if sort and SORT[sort] != "NAME":
            unsupported()
        sort = "이름"
    if direction in {"저렴한순", "싼순", "비싼순"}:
        if sort and SORT[sort] != "PRICE":
            unsupported()
        sort = "가격"
    sort_by = SORT.get(sort, "DIVIDEND_YIELD" if minimum else "NAME")
    return {
        "conditions": {
            "region": REGIONS.get(region),
            "minDividendYieldPct": float(minimum) if minimum else None,
            "riskLevel": RISK.get(level),
        },
        "sortBy": sort_by,
        "sortDirection": DIRECTION.get(
            direction, "DESC" if sort_by == "DIVIDEND_YIELD" else "ASC"
        ),
    }

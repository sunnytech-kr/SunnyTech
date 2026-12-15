package com.sunnytech.api.dividend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sunnytech.api.dividend.repository.DividendListMapper;
import com.sunnytech.api.dividend.service.DividendListService;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import org.junit.jupiter.api.Test;

class DividendListCountTest {
  @Test
  void enforcesSafePageTotalsWithoutOverflow() {
    var mapper = mock(DividendListMapper.class);
    var service = new DividendListService(mapper);
    long max = 9_007_199_254_740_991L;
    when(mapper.count(any())).thenReturn(max, max + 1);

    var page = service.find(1, null, null, null, null, "0", "1");
    assertEquals(max, page.totalElements());
    assertEquals(max, page.totalPages());
    var failure =
        assertThrows(
            BusinessException.class, () -> service.find(1, null, null, null, null, "0", "1"));
    assertEquals(ErrorCode.DIVIDEND_DATA_INTEGRITY_ERROR, failure.errorCode());
  }
}

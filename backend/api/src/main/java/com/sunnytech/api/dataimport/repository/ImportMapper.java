package com.sunnytech.api.dataimport.repository;

import com.sunnytech.api.dataimport.dto.ImportRequest;
import com.sunnytech.api.global.GeneratedId;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.*;

@Mapper
public interface ImportMapper {
  record Run(
      long id,
      String source,
      String status,
      LocalDateTime requested,
      LocalDateTime started,
      LocalDateTime completed,
      String failure,
      String result) {}

  @Insert(
      """
INSERT INTO operation_log
(operation_type,member_id,data_source,mode,from_date,to_date,active_range_key,request_json,status,requested_at)
VALUES ('DATA_IMPORT',#{actor},#{r.dataSource},'MANUAL',#{r.from},#{r.to},#{range},#{payload},'QUEUED',#{now})
""")
  @Options(useGeneratedKeys = true, keyProperty = "key.id", keyColumn = "id")
  void enqueue(
      @Param("key") GeneratedId key,
      @Param("actor") long actor,
      @Param("r") ImportRequest request,
      @Param("range") String range,
      @Param("payload") String payload,
      @Param("now") LocalDateTime now);

  String PROJECTION =
      "SELECT id,data_source,status,requested_at,started_at,completed_at,failure_code,result_json"
          + " FROM operation_log WHERE operation_type='DATA_IMPORT'";

  @Select(PROJECTION + " AND id=#{id}")
  Run find(@Param("id") long id);

  @Select(PROJECTION + " AND active_range_key=#{range} AND status IN ('QUEUED','PROCESSING')")
  Run active(@Param("range") String range);
}

mock_provider "aws" {}

variables {
  allowed_account_id = "000000000000"
}

run "private_mysql" {
  command = plan

  assert {
    condition = (
      !aws_db_instance.mysql.publicly_accessible &&
      !aws_db_instance.mysql.multi_az &&
      aws_db_instance.mysql.availability_zone == "ap-southeast-2a" &&
      aws_db_instance.mysql.storage_encrypted &&
      aws_db_instance.mysql.manage_master_user_password &&
      aws_db_instance.mysql.deletion_protection &&
      !aws_db_instance.mysql.skip_final_snapshot &&
      aws_db_instance.mysql.backup_retention_period == 7 &&
      anytrue([for p in aws_db_parameter_group.mysql.parameter :
        p.name == "require_secure_transport" && p.value == "ON"
      ])
    )
    error_message = "Check MySQL placement, TLS, credentials and recovery settings."
  }
}

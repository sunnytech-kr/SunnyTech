resource "aws_db_subnet_group" "mysql" {
  name       = "sunnytech-mysql"
  subnet_ids = [for subnet in aws_subnet.database : subnet.id]
}

resource "aws_db_parameter_group" "mysql" {
  name   = "sunnytech-mysql84"
  family = "mysql8.4"

  parameter {
    name  = "require_secure_transport"
    value = "ON"
  }
}

resource "aws_db_instance" "mysql" {
  identifier                  = "sunnytech-mysql"
  engine                      = "mysql"
  engine_version              = "8.4"
  instance_class              = "db.t4g.micro"
  allocated_storage           = 20
  storage_type                = "gp3"
  storage_encrypted           = true
  multi_az                    = false
  availability_zone           = aws_subnet.app.availability_zone
  publicly_accessible         = false
  db_subnet_group_name        = aws_db_subnet_group.mysql.name
  vpc_security_group_ids      = [aws_security_group.database.id]
  parameter_group_name        = aws_db_parameter_group.mysql.name
  db_name                     = "sunnytech"
  username                    = "sunnyadmin"
  manage_master_user_password = true
  backup_retention_period     = 7
  deletion_protection         = true
  skip_final_snapshot         = false
  final_snapshot_identifier   = "sunnytech-mysql-final"
  copy_tags_to_snapshot       = true
  auto_minor_version_upgrade  = true
}

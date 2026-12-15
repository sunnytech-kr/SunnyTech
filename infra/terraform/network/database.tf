locals {
  db_zones = {
    primary   = "ap-southeast-2a"
    secondary = "ap-southeast-2b"
  }
}

resource "aws_subnet" "database" {
  for_each                = local.db_zones
  vpc_id                  = aws_vpc.main.id
  availability_zone       = each.value
  cidr_block              = cidrsubnet(aws_vpc.main.cidr_block, 8, each.key == "primary" ? 3 : 4)
  map_public_ip_on_launch = false
  tags                    = { Name = "sunnytech-db-${each.key}" }
}

resource "aws_route_table" "database" {
  vpc_id = aws_vpc.main.id
  route  = []
  tags   = { Name = "sunnytech-db-local" }
}

resource "aws_route_table_association" "database" {
  for_each       = aws_subnet.database
  subnet_id      = each.value.id
  route_table_id = aws_route_table.database.id
}

resource "aws_security_group" "database" {
  name_prefix = "sunnytech-db-"
  vpc_id      = aws_vpc.main.id
  tags        = { Name = "sunnytech-db" }
}

resource "aws_vpc_security_group_ingress_rule" "mysql" {
  security_group_id            = aws_security_group.database.id
  referenced_security_group_id = aws_security_group.server["app"].id
  ip_protocol                  = "tcp"
  from_port                    = 3306
  to_port                      = 3306
}

resource "aws_vpc_security_group_egress_rule" "mysql" {
  security_group_id            = aws_security_group.server["app"].id
  referenced_security_group_id = aws_security_group.database.id
  ip_protocol                  = "tcp"
  from_port                    = 3306
  to_port                      = 3306
}

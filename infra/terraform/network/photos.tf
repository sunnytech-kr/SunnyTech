variable "photo_imds_guard_verified" {
  type        = bool
  default     = false
  nullable    = false
  description = "Enable only after installing and verifying the IMDS guard on this app host. Disable before replacing the instance."
}

resource "aws_iam_role_policy" "plant_photos" {
  count = var.photo_imds_guard_verified ? 1 : 0
  name  = "SunnyTechPlantPhotos"
  role  = aws_iam_role.server["app"].name
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = ["s3:GetObject", "s3:PutObject", "s3:DeleteObject"]
      Resource  = "arn:aws:s3:::sunnytech-plant-photos-${var.allowed_account_id}-ap-southeast-2/plant-photos/*"
      Condition = { Bool = { "aws:SecureTransport" = "true" } }
    }]
  })
}

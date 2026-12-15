variable "allowed_account_id" {
  type        = string
  description = "AWS account ID authorized for this deployment."
  nullable    = false

  validation {
    condition     = can(regex("^[0-9]{12}$", var.allowed_account_id))
    error_message = "Enter a 12-digit AWS account ID."
  }
}

provider "aws" {
  region              = "ap-southeast-2"
  allowed_account_ids = [var.allowed_account_id]
}

data "aws_caller_identity" "current" {}

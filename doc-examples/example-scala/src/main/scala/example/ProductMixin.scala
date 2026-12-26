package example

import com.fasterxml.jackson.annotation.JsonProperty

trait ProductMixin:
  @JsonProperty("p_name")
  def name: String

  @JsonProperty("p_quantity")
  def quantity: Int

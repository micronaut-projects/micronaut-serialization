package example

final class Point private (x: Int, y: Int):
  def coords: (Int, Int) = (x, y)

object Point:
  def valueOf(x: Int, y: Int): Point = Point(x, y)

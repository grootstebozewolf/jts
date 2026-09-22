/*
 * Copyright (c) 2026 grootstebozewolf
 *
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * and Eclipse Distribution License v. 1.0 which accompanies this distribution.
 * The Eclipse Public License is available at http://www.eclipse.org/legal/epl-v20.html
 * and the Eclipse Distribution License is available at
 *
 * http://www.eclipse.org/org/documents/edl-v10.php.
 */
package org.locationtech.jts.geom.curve;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.CoordinateFilter;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.util.AffineTransformation;
import org.locationtech.jts.io.curve.CurveWKTReader;

import junit.textui.TestRunner;
import test.jts.GeometryTestCase;

/**
 * CRV-XFRM: a coordinate-mutating filter must reach the structural members,
 * not just the flat parent sequence.
 * <p>
 * {@code AffineTransformation.transform} (and every other
 * {@code CoordinateFilter} / {@code CoordinateSequenceFilter} user) walks the
 * inherited flat view. The structural members are separate objects, kept in
 * step only by <em>accidental aliasing</em>: {@code concatMembers} builds the
 * flat sequence from the members' backing arrays, so mutating a flat
 * coordinate mutates the member's -- except each member's first control
 * point, which the concatenation skips as a duplicate junction and which
 * therefore never moves. Translating
 * {@code COMPOUNDCURVE ((0 0, 10 0), CIRCULARSTRING (10 0, 15 5, 20 0))}
 * by (100, 0) yielded
 * {@code COMPOUNDCURVE ((100 0, 110 0), CIRCULARSTRING (10 0, 115 5, 120 0))}:
 * the 10-unit arc became a 110-unit one bulging to y~24, and the translated
 * CurvePolygon's closing chord detached from its shell. The legacy
 * flat-coordinate constructor is worse -- its wrapped member holds a
 * <em>copy</em>, so no part of it moves at all.
 * <p>
 * The contract under test: after any transform, every member starts where the
 * previous member ends, and member coordinates agree with the flat view.
 */
public class CurveTransformSyncTest extends GeometryTestCase {

  private static final double TOL = 1.0e-9;

  public static void main(String[] args) {
    TestRunner.run(CurveTransformSyncTest.class);
  }

  public CurveTransformSyncTest(String name) { super(name); }

  private static Geometry readCurve(String wkt) throws Exception {
    return new CurveWKTReader().read(wkt);
  }

  private static final AffineTransformation TRANSLATE_100 =
      AffineTransformation.translationInstance(100, 0);

  /** Every member must start where the previous one ends. */
  private static void checkJunctionContinuity(CompoundCurve cc) {
    for (int i = 1; i < cc.getNumMembers(); i++) {
      LineString prev = cc.getMemberN(i - 1);
      Coordinate end = prev.getCoordinateN(prev.getNumPoints() - 1);
      Coordinate start = cc.getMemberN(i).getCoordinateN(0);
      assertTrue("member " + i + " starts at " + start
          + " but member " + (i - 1) + " ends at " + end,
          start.equals2D(end, TOL));
    }
  }

  /** The junction control point must move with the rest of the curve. */
  public void testTranslatedCompoundCurveMovesTheJunction() throws Exception {
    CompoundCurve cc = (CompoundCurve) readCurve(
        "COMPOUNDCURVE ((0 0, 10 0), CIRCULARSTRING (10 0, 15 5, 20 0))");
    CompoundCurve moved = (CompoundCurve) TRANSLATE_100.transform(cc);
    assertTrue("arc member must start at the translated junction (110 0), got "
        + moved.getMemberN(1).getCoordinateN(0),
        moved.getMemberN(1).getCoordinateN(0).equals2D(new Coordinate(110, 0), TOL));
    checkJunctionContinuity(moved);
  }

  /** A garbled junction shows up as a wildly wrong arc envelope. */
  public void testTranslatedCompoundCurveEnvelope() throws Exception {
    Geometry cc = readCurve(
        "COMPOUNDCURVE ((0 0, 10 0), CIRCULARSTRING (10 0, 15 5, 20 0))");
    Geometry moved = TRANSLATE_100.transform(cc);
    Envelope env = moved.getEnvelopeInternal();
    Envelope expected = new Envelope(100, 120, 0, 5);
    assertTrue("translated envelope should be " + expected + ", got " + env,
        Math.abs(env.getMinX() - expected.getMinX()) < TOL
        && Math.abs(env.getMaxX() - expected.getMaxX()) < TOL
        && Math.abs(env.getMinY() - expected.getMinY()) < TOL
        && Math.abs(env.getMaxY() - expected.getMaxY()) < TOL);
  }

  /** The CurvePolygon's structural shell must stay a connected ring. */
  public void testTranslatedCurvePolygonShellStaysConnected() throws Exception {
    CurvePolygon cp = (CurvePolygon) readCurve(
        "CURVEPOLYGON (COMPOUNDCURVE (CIRCULARSTRING (-5 0, 0 5, 5 0), (5 0, -5 0)))");
    CurvePolygon moved = (CurvePolygon) TRANSLATE_100.transform(cp);
    CompoundCurve shell = (CompoundCurve) moved.getExteriorCurve();
    assertTrue("closing chord must start at the translated junction (105 0), got "
        + shell.getMemberN(1).getCoordinateN(0),
        shell.getMemberN(1).getCoordinateN(0).equals2D(new Coordinate(105, 0), TOL));
    checkJunctionContinuity(shell);
  }

  /** A raw CoordinateFilter mutation must reach the members too. */
  public void testCoordinateFilterReachesTheMembers() throws Exception {
    CompoundCurve cc = (CompoundCurve) readCurve(
        "COMPOUNDCURVE ((0 0, 10 0), CIRCULARSTRING (10 0, 15 5, 20 0))");
    cc.apply(new CoordinateFilter() {
      public void filter(Coordinate coord) { coord.x += 100; }
    });
    cc.geometryChanged();
    assertTrue("arc member must start at the shifted junction (110 0), got "
        + cc.getMemberN(1).getCoordinateN(0),
        cc.getMemberN(1).getCoordinateN(0).equals2D(new Coordinate(110, 0), TOL));
    checkJunctionContinuity(cc);
  }

  /**
   * The legacy flat-coordinate constructor wraps its points as a single
   * member holding a copy, so today no part of the member moves at all.
   */
  public void testLegacyFlatCompoundCurveTransformMovesItsMember() throws Exception {
    CurveGeometryFactory f = new CurveGeometryFactory();
    CompoundCurve cc = f.createCompoundCurve(
        f.getCoordinateSequenceFactory().create(new Coordinate[] {
            new Coordinate(0, 0), new Coordinate(10, 0), new Coordinate(20, 5) }));
    CompoundCurve moved = (CompoundCurve) TRANSLATE_100.transform(cc);
    assertTrue("wrapped member must start at (100 0), got "
        + moved.getMemberN(0).getCoordinateN(0),
        moved.getMemberN(0).getCoordinateN(0).equals2D(new Coordinate(100, 0), TOL));
  }

  /** AT-S guard: a rotated CircularString stays a CircularString. */
  public void testRotatedCircularStringStaysCircularString() throws Exception {
    Geometry arc = readCurve("CIRCULARSTRING (-10 0, 0 10, 10 0)");
    Geometry rotated = AffineTransformation.rotationInstance(Math.PI / 4).transform(arc);
    assertTrue("rotation must preserve the CircularString type, got "
        + rotated.getGeometryType(), rotated instanceof CircularString);
    double d = 10.0 / Math.sqrt(2.0);
    assertTrue("rotated mid control point should be (-d, d)",
        ((CircularString) rotated).getCoordinateN(1).equals2D(new Coordinate(-d, d), 1.0e-9));
  }
}

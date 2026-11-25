import { QueryClient } from "@tanstack/react-query";
import { createRouter } from "@tanstack/react-router";
import { describe, expect, it } from "vitest";

import { routeTree } from "@/routeTree.gen";
import { SITE_URL, SOCIAL_IMAGE_URL } from "@/lib/seo";
import { sitemapStaticPaths, sitemapXML } from "@/lib/sitemap";

describe("SEO public routes", () => {
  it("includes only the public home page in the sitemap", () => {
    const router = createRouter({ routeTree, context: { queryClient: new QueryClient() } });

    expect(sitemapStaticPaths(router)).toEqual(["/"]);
  });

  it("uses the confirmed official URL for the site and social image", () => {
    expect(SITE_URL).toBe("https://ogrin2.lovable.app");
    expect(new URL(SOCIAL_IMAGE_URL).origin).toBe(SITE_URL);
    expect(new URL(SOCIAL_IMAGE_URL).pathname).toMatch(/^\/__l5e\/assets-v1\/.+\/ogrin-opengraph\.(jpg|png)$/);
  });

  it("builds a sitemap on the official URL without synthetic modification dates", () => {
    const xml = sitemapXML(SITE_URL, [{ path: "/" }]);

    expect(xml).toContain("<loc>https://ogrin2.lovable.app/</loc>");
    expect(xml).not.toContain("<lastmod>");
  });
});

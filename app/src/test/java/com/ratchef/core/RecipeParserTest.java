package com.ratchef.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class RecipeParserTest {

    private static final String EN =
            "🍝 Creamy Garlic Pasta 🍝\n\nServes 2\n\nIngredients:\n"
                    + "🔸 200g spaghetti\n🔸 2 tbsp butter\n🔸 4 cloves garlic, minced\n🔸 1 cup heavy cream\n"
                    + "🔸 1/2 cup grated parmesan\n🔸 Salt & pepper to taste\n\nInstructions:\n"
                    + "1️⃣ Cook the spaghetti until al dente.\n2️⃣ Melt butter, add garlic.\n"
                    + "3️⃣ Add cream and parmesan.\n4️⃣ Toss and serve.\n\nSave this for later! 📌\n#pasta #dinner";

    private static final String DE =
            "Linsen-Curry 🌱\nZutaten (für 4 Portionen):\n- Rote Linsen: 250 g\n- 1 Dose Kokosmilch (400 ml)\n"
                    + "- 2 EL Currypaste\n- 1,5 TL Kurkuma\n- Salz nach Geschmack\nZubereitung:\n"
                    + "Zwiebel fein hacken und anschwitzen. Currypaste kurz mitrösten. Linsen und Kokosmilch dazugeben "
                    + "und 15 Minuten köcheln lassen. Mit Salz abschmecken und mit Reis servieren.\nKcal: 420 | Protein: 18g";

    private static final String NO_HEADERS =
            "The easiest protein oats\n80g oats\n1 scoop protein powder\n250ml milk\n½ banana, sliced\n"
                    + "Mix oats, protein powder and milk in a pot and cook on medium heat for about 5 minutes.\n"
                    + "Macros: 520 kcal, 45g protein";

    @Test
    public void englishWithHeaders() {
        Recipe r = RecipeParser.parse(EN);
        assertEquals("Creamy Garlic Pasta", r.title);
        assertEquals(2, r.servings);
        assertEquals(6, r.ingredients.size());
        assertEquals(4, r.steps.size());
        Ingredient garlic = r.ingredients.get(2);
        assertEquals(4.0, garlic.qty, 1e-9);
        assertEquals("clove", garlic.unit);
        assertEquals("Garlic", garlic.name);
        assertEquals("minced", garlic.note);
        assertEquals("½ cup Grated parmesan", r.ingredients.get(4).display());
        assertTrue(!r.ingredients.get(5).hasQty());
    }

    @Test
    public void germanTrailingAmountsAndProseSteps() {
        Recipe r = RecipeParser.parse(DE);
        assertEquals(4, r.servings);
        assertEquals("250 g Rote Linsen", r.ingredients.get(0).display());
        assertEquals("can", r.ingredients.get(1).unit);
        assertEquals(1.5, r.ingredients.get(3).qty, 1e-9);
        assertEquals("tsp", r.ingredients.get(3).unit);
        assertEquals(4, r.steps.size()); // paragraph split into sentences, macros line dropped
    }

    @Test
    public void noHeaders() {
        Recipe r = RecipeParser.parse(NO_HEADERS);
        assertEquals("The easiest protein oats", r.title);
        assertEquals(4, r.ingredients.size());
        assertEquals(1, r.steps.size());
    }

    @Test
    public void scalingAndFormatting() {
        Ingredient i = RecipeParser.parseIngredient("1 1/2 tbsp olive oil");
        assertEquals("4 ½ tbsp Olive oil", i.scaled(3).display());
        assertEquals("1–2 tsp Chili flakes", RecipeParser.parseIngredient("1-2 tsp chili flakes").display());
        assertEquals("1 pinch Salt", RecipeParser.parseIngredient("Pinch of salt").display());
    }

    @Test
    public void metricConversion() {
        assertEquals("250 g Flour", Metric.convert(RecipeParser.parseIngredient("2 cups flour")).display());
        assertEquals("360 ml Heavy cream", Metric.convert(RecipeParser.parseIngredient("1 1/2 cups heavy cream")).display());
        assertEquals("75 g Grated parmesan", Metric.convert(RecipeParser.parseIngredient("3/4 cup grated parmesan")).display());
        assertEquals("455 g Ground beef", Metric.convert(RecipeParser.parseIngredient("1 lb ground beef")).display());
        assertEquals("225 g Cream cheese", Metric.convert(RecipeParser.parseIngredient("8 oz cream cheese")).display());
        assertEquals("115 g Butter", Metric.convert(RecipeParser.parseIngredient("1 stick butter")).display());
        assertEquals("2 tbsp Olive oil", Metric.convert(RecipeParser.parseIngredient("2 tbsp olive oil")).display());
        assertEquals("Bake at 175 °C for 25 min.", Metric.convertText("Bake at 350°F for 25 min."));
        assertEquals("Grease a 23×33 cm pan.", Metric.convertText("Grease a 9x13 inch pan."));
        assertEquals("Cook for 10 minutes.", Metric.convertText("Cook for 10 minutes."));
    }

    private static String key(String name, String unit) {
        Canon.Match m = Canon.match(name, unit);
        return m == null ? "-" : m.key();
    }

    @Test
    public void dictionaryMatchesAcrossLanguages() {
        assertEquals("onion|yellow|", key("Yellow onion", ""));
        assertEquals("onion|red|", key("Rote Zwiebel", ""));
        assertEquals("onion||", key("Zwiebeln", ""));
        assertEquals("garlic||", key("Knoblauchzehen", ""));
        assertEquals("cream_cheese||", key("Frischkäse", ""));
        assertEquals("chickpeas||", key("Kichererbsen", ""));
        assertEquals("eggs||", key("Eier", ""));
        assertEquals("rice||", key("Basmati Reis", ""));
        assertEquals("wine|white|", key("Weißwein", ""));
        assertEquals("lemon||juice", key("Squeezes of lemon juice", "dash"));
        assertEquals("lemon||juice", key("Zitronensaft", ""));
        assertEquals("chicken_stock||", key("Chicken stock", ""));
        assertEquals("pineapple||", key("Pineapple", ""));
        assertEquals("paprika_powder||", key("Paprika", "tsp"));
        assertEquals("bell_pepper||", key("Paprika", ""));
        assertEquals("salt_pepper||", key("Salz und Pfeffer", ""));
        assertEquals("feta||", key("Feta cheese", ""));
        assertEquals("pumpkin||", key("Butternut squash", ""));
        assertEquals("-", key("Gochujang", ""));
        assertEquals("POTATO", Canon.veggieInText("Kartoffelsalat"));
        assertEquals("TOMATO", Canon.veggieInText("Tomato basil pasta"));
    }

    @Test
    public void shoppingLanguageAndAutoMerge() {
        Ingredient en = RecipeParser.parseIngredient("1 onion");
        Ingredient de = RecipeParser.parseIngredient("2 Zwiebeln");
        assertEquals(ShoppingMerger.key(en), ShoppingMerger.key(de));
        assertEquals("3 Zwiebeln", ShoppingFormat.line(ShoppingMerger.combine(en, de), true));
        assertEquals("3 Onions", ShoppingFormat.line(ShoppingMerger.combine(en, de), false));
        assertEquals("2 EL Olivenöl", ShoppingFormat.line(RecipeParser.parseIngredient("2 tbsp olive oil"), true));
        assertEquals("2 Zehen Knoblauch",
                ShoppingFormat.line(Canon.normalize(RecipeParser.parseIngredient("2 Knoblauchzehen")), true));
        assertEquals(Canon.Aisle.DAIRY, ShoppingFormat.aisle(RecipeParser.parseIngredient("200 ml Schlagobers")));
    }

    @Test
    public void mergeSuggestions() {
        List<Ingredient> l = new ArrayList<>();
        l.add(RecipeParser.parseIngredient("½ yellow onion"));
        l.add(RecipeParser.parseIngredient("eine rote Zwiebel"));
        l.add(RecipeParser.parseIngredient("2 squeezes of lemon juice"));
        l.add(RecipeParser.parseIngredient("1 lemon"));
        l.add(RecipeParser.parseIngredient("2 tbsp gochujang paste"));
        l.add(RecipeParser.parseIngredient("1 tbsp gochujang"));
        l.add(RecipeParser.parseIngredient("200 g spaghetti"));
        List<ShoppingSuggestions.Suggestion> s = ShoppingSuggestions.compute(l, true);
        assertEquals(3, s.size());
        assertEquals("2 Zwiebeln (1 ½ benötigt; gelb, rot)", ShoppingFormat.line(s.get(0).merged, true));
        assertEquals("kinds", s.get(0).reason);
        assertEquals("2 Zitronen (1 ½ benötigt)", ShoppingFormat.line(s.get(1).merged, true));
        assertEquals("3 tbsp Gochujang", ShoppingFormat.line(s.get(2).merged, false));

        List<Ingredient> lone = new ArrayList<>();
        lone.add(RecipeParser.parseIngredient("2 tbsp lemon juice"));
        List<ShoppingSuggestions.Suggestion> s2 = ShoppingSuggestions.compute(lone, false);
        assertEquals(1, s2.size());
        assertEquals("1 Lemon (⅔ needed; for the juice)", ShoppingFormat.line(s2.get(0).merged, false));
    }

    @Test
    public void spanishCaptionAndLanguage() {
        String es = "Pasta cremosa de ajo\nIngredientes:\n- 200 gramos de espaguetis\n- 2 cucharadas de mantequilla\n"
                + "- 3 dientes de ajo\n- una taza de nata\n- una pizca de sal\nPreparación:\n"
                + "1. Cocina la pasta hasta que esté al dente.\n2. Derrite la mantequilla con el ajo y añade la nata.";
        Recipe r = RecipeParser.parse(es);
        assertEquals(5, r.ingredients.size());
        assertEquals(2, r.steps.size());
        assertEquals("g", r.ingredients.get(0).unit);
        assertEquals("Espaguetis", r.ingredients.get(0).name);
        assertEquals("tbsp", r.ingredients.get(1).unit);
        assertEquals("clove", r.ingredients.get(2).unit);
        assertEquals("cup", r.ingredients.get(3).unit);
        assertEquals("pinch", r.ingredients.get(4).unit);
        assertEquals("es", LanguageGuess.guess(es));
        assertEquals("de", LanguageGuess.guess(DE));
        assertEquals("en", LanguageGuess.guess(EN));

        Recipe.Translation t = new Recipe.Translation();
        t.title = "Creamy garlic pasta";
        t.ingredients.add(new Ingredient(200, Double.NaN, "g", "Spaghetti", ""));
        t.steps.add("Cook the pasta.");
        Recipe shown = r.translatedCopy(t);
        assertEquals("Creamy garlic pasta", shown.title);
        assertEquals(200.0, shown.ingredients.get(0).qty, 1e-9);
        assertEquals(r.servings, shown.servings);
    }

    @Test
    public void shareTextRoundTrip() {
        Recipe r = RecipeParser.parse(EN);
        String text = RecipeText.format(r.title, 3, r.ingredients, r.steps, "https://www.instagram.com/reel/abc/", false);
        Recipe back = RecipeParser.parse(text);
        assertEquals(r.title, back.title);
        assertEquals(3, back.servings);
        assertEquals(r.ingredients.size(), back.ingredients.size());
        assertEquals(r.steps.size(), back.steps.size());
        for (int i = 0; i < r.ingredients.size(); i++) {
            assertEquals(r.ingredients.get(i).display(), back.ingredients.get(i).display());
        }
        Recipe de = RecipeParser.parse(DE);
        Recipe backDe = RecipeParser.parse(RecipeText.format(de.title, 4, de.ingredients, de.steps, "", true));
        assertEquals(4, backDe.servings);
        assertEquals(de.ingredients.size(), backDe.ingredients.size());
        assertEquals(de.steps.size(), backDe.steps.size());
    }

    private static List<Ingredient> ings(String... lines) {
        List<Ingredient> l = new ArrayList<>();
        for (String s : lines) l.add(RecipeParser.parseIngredient(s));
        return l;
    }

    @Test
    public void pantryMatching() {
        List<List<Ingredient>> recipes = new ArrayList<>();
        recipes.add(ings("2 yellow onions", "200 g feta cheese", "1 tbsp olive oil", "salt", "3 tomatoes"));   // 0
        recipes.add(ings("1 Schalotte", "200 ml Sahne", "250 g Nudeln"));                                       // 1
        recipes.add(ings("500 g chicken breast", "1 cup rice", "2 tbsp soy sauce"));                            // 2
        recipes.add(ings("2 tbsp gochujang paste", "200 g mozarella"));                                         // 3
        List<String> pantry = Arrays.asList("Zwiebeln", "Fetakäse", "2 Paradeiser", "Gochujang", "Mozzarella");

        List<PantryMatcher.Result> res = PantryMatcher.rank(pantry, recipes, true);
        assertEquals(0, res.get(0).index);          // everything there (oil + salt assumed)
        assertTrue(res.get(0).complete());
        assertEquals(3, res.get(0).counted);
        assertEquals(3, res.get(1).index);          // typo + compound still match
        assertTrue(res.get(1).complete());
        PantryMatcher.Result shallot = res.get(2);
        assertEquals(1, shallot.index);             // shallot ~ onion as a swap
        assertEquals("Zwiebeln", shallot.swaps.get(0));
        assertEquals(2, shallot.missing.size());
        assertEquals(3, res.size());                // chicken/rice recipe: nothing in common -> not listed
    }

    @Test
    public void dietAndEffortTags() {
        assertEquals(RecipeTags.Diet.VEGETARIAN, RecipeTags.diet(RecipeParser.parse(EN).ingredients)); // butter, cream
        assertEquals(RecipeTags.Diet.VEGAN, RecipeTags.diet(ings("250 g Rote Linsen", "400 ml Kokosmilch",
                "1 Zwiebel", "500 ml Gemüsebrühe", "2 EL Currypaste")));
        assertEquals(RecipeTags.Diet.VEGAN, RecipeTags.diet(ings("200 ml oat milk", "100 g vegan cheese", "1 tbsp peanut butter")));
        assertEquals(RecipeTags.Diet.MEAT, RecipeTags.diet(ings("500 ml Hühnerbrühe", "1 Zwiebel")));
        assertEquals(RecipeTags.Diet.MEAT, RecipeTags.diet(ings("2 tbsp fish sauce", "200 g rice noodles")));
        assertEquals(RecipeTags.Diet.MEAT, RecipeTags.diet(ings("200 g pollo", "1 cebolla")));
        assertEquals(RecipeTags.Diet.VEGETARIAN, RecipeTags.diet(ings("3 Eier", "100 g Mehl")));

        Recipe quick = RecipeParser.parse(EN);
        assertEquals(RecipeTags.Effort.QUICK, RecipeTags.effort(quick.ingredients, quick.steps, quick.caption));
        List<String> slow = Arrays.asList("Marinate the pork overnight.", "Roast for 3 hours at 150 °C.");
        assertEquals(RecipeTags.Effort.WEEKEND, RecipeTags.effort(ings("1 kg pork shoulder"), slow, ""));
        assertEquals(30, RecipeTags.minutes(Arrays.asList("Cook pasta 10 minutes.", "Simmer for 15-20 min."), ""));
        assertEquals(25, RecipeTags.minutes(Arrays.asList("Mix."), "Fertig in 25 Minuten!"));
        assertEquals(90, RecipeTags.minutes(Arrays.asList("Bake for 1.5 hours."), ""));
        assertEquals(RecipeTags.Effort.EVERYDAY, RecipeTags.effort(ings("1 Zwiebel", "500 g Faschiertes"),
                Arrays.asList("Anbraten 10 Minuten.", "Köcheln lassen 40 Minuten."), ""));
    }

    @Test
    public void mealTypes() {
        List<String> none = new ArrayList<>();
        assertEquals(RecipeTags.Meal.SWEET, RecipeTags.meal("Fluffy Banana Pancakes", ings("2 bananas", "1 egg"), none));
        assertEquals(RecipeTags.Meal.SWEET, RecipeTags.meal("Kaiserschmarrn", ings("3 Eier", "200 ml Milch"), none));
        assertEquals(RecipeTags.Meal.SWEET, RecipeTags.meal("Mama's recipe",
                ings("200 g flour", "100 g sugar", "1 tsp vanilla", "50 g chocolate", "2 eggs"), none));
        assertEquals(RecipeTags.Meal.MEAL, RecipeTags.meal("Creamy Garlic Pasta", RecipeParser.parse(EN).ingredients, none));
        assertEquals(RecipeTags.Meal.MEAL, RecipeTags.meal("Schnelles Linsen-Curry", RecipeParser.parse(DE).ingredients, none));
        assertEquals(RecipeTags.Meal.MEAL, RecipeTags.meal("Chocolate chili", ings("500 g beef", "1 onion"), none)); // main wins
        assertEquals(RecipeTags.Meal.SNACK, RecipeTags.meal("Beetroot hummus", ings("1 can chickpeas", "1 beetroot"), none));
        assertEquals(RecipeTags.Meal.SNACK, RecipeTags.meal("Quick one", ings("1 avocado", "1 lime", "salt"), Arrays.asList("Mash.")));
        assertEquals(RecipeTags.Meal.MEAL, RecipeTags.meal("Tonight", ings("500 g chicken breast", "1 cup rice", "1 onion"), none));
    }

    private static Recipe rec(String id, String title, String url, String... lines) {
        Recipe r = new Recipe();
        r.id = id;
        r.title = title;
        r.sourceUrl = url;
        r.ingredients.addAll(ings(lines));
        return r;
    }

    @Test
    public void duplicates() {
        assertEquals("instagram:C9abc_1", Duplicates.sourceKey("https://www.instagram.com/reel/C9abc_1/?igsh=xyz"));
        assertEquals("instagram:C9abc_1", Duplicates.sourceKey("https://instagram.com/someone/p/C9abc_1"));
        assertEquals("youtube:dQw4w9WgXcQ", Duplicates.sourceKey("https://youtube.com/shorts/dQw4w9WgXcQ?si=1"));
        assertEquals("youtube:dQw4w9WgXcQ", Duplicates.sourceKey("https://youtu.be/dQw4w9WgXcQ"));

        List<Recipe> saved = new ArrayList<>();
        saved.add(rec("1", "Creamy garlic pasta", "https://www.instagram.com/reel/AAA/",
                "200 g spaghetti", "4 cloves garlic", "200 ml cream", "50 g parmesan", "salt"));
        saved.add(rec("2", "Linsen-Curry", "", "250 g rote Linsen", "400 ml Kokosmilch", "1 Zwiebel", "2 EL Currypaste"));

        // same reel, different link form
        Duplicates.Hit h = Duplicates.find(rec("x", "whatever", "https://instagram.com/reel/AAA?igsh=1"), saved);
        assertEquals("1", h.existing.id);
        assertTrue(h.sameSource);
        // reposted elsewhere, German ingredient names, slightly different amounts
        h = Duplicates.find(rec("y", "Cremige Knoblauch-Pasta", "https://www.instagram.com/reel/BBB/",
                "250 g Spaghetti", "3 Knoblauchzehen", "250 ml Sahne", "40 g Parmesan"), saved);
        assertEquals("1", h.existing.id);
        assertTrue(!h.sameSource);
        // different dish sharing a few things: no warning
        assertEquals(null, Duplicates.find(rec("z", "Tomato pasta", "",
                "200 g spaghetti", "4 tomatoes", "1 onion", "basil"), saved));
    }

    @Test
    public void webRecipeJsonLd() {
        String html = "<html><head><title>Peanut Eggs | Blog</title>"
                + "<script type=\"application/ld+json\">{\"@context\":\"https://schema.org\",\"@graph\":["
                + "{\"@type\":\"WebPage\",\"name\":\"x\"},"
                + "{\"@type\":[\"Recipe\"],\"name\":\"Peanut Gochujang Chili Eggs\",\"recipeYield\":[\"2\",\"2 portions\"],"
                + "\"totalTime\":\"PT10M\",\"recipeIngredient\":[\"4 eggs, at room temperature\","
                + "\"2 garlic cloves, finely chopped\",\"1 tablespoon gochujang\",\"&frac12; tablespoon rice wine vinegar\","
                + "\"150 ml chicken or vegetable stock\"],"
                + "\"recipeInstructions\":[{\"@type\":\"HowToSection\",\"name\":\"Eggs\",\"itemListElement\":["
                + "{\"@type\":\"HowToStep\",\"text\":\"Boil the eggs for 6 minutes.\"}]},"
                + "{\"@type\":\"HowToStep\",\"text\":\"Stir-fry garlic &amp; ginger for 30 seconds.\"}]}]}</script>"
                + "</head><body>blog text</body></html>";
        Recipe r = WebRecipeParser.parse(html);
        assertEquals("Peanut Gochujang Chili Eggs", r.title);
        assertEquals(2, r.servings);
        assertEquals(5, r.ingredients.size());
        assertEquals("4 Eggs (at room temperature)", r.ingredients.get(0).display());
        assertEquals("½ tbsp Rice wine vinegar", r.ingredients.get(3).display());
        assertEquals(2, r.steps.size());
        assertEquals("Stir-fry garlic & ginger for 30 seconds.", r.steps.get(1));
        assertEquals(10, RecipeTags.minutes(r.steps, r.caption));
    }

    @Test
    public void webRecipeWprmPrintPage() {
        String html = "<html><head><title>Peanut Gochujang Chili Eggs - Myriad Recipes</title></head><body>"
                + "<h2 class=\"wprm-recipe-name wprm-block-text-bold\">Peanut Gochujang Chili Eggs</h2>"
                + "<span class=\"wprm-recipe-servings wprm-recipe-details\">2</span> portions"
                + "<span class=\"wprm-recipe-details wprm-recipe-total_time wprm-recipe-total_time-minutes\">10 minutes</span>"
                + "<ul class=\"wprm-recipe-ingredients\">"
                + "<li class=\"wprm-recipe-ingredient\" style=\"x\"><span class=\"wprm-recipe-ingredient-amount\">4</span>&#32;"
                + "<span class=\"wprm-recipe-ingredient-name\">eggs</span>&#32;<span class=\"wprm-recipe-ingredient-notes wprm-recipe-ingredient-notes-faded\">at room temperature</span></li>"
                + "<li class=\"wprm-recipe-ingredient\"><span class=\"wprm-recipe-ingredient-amount\">&frac12;</span>&#32;"
                + "<span class=\"wprm-recipe-ingredient-unit\">tablespoon</span>&#32;<span class=\"wprm-recipe-ingredient-name\">rice wine vinegar</span></li>"
                + "<li class=\"wprm-recipe-ingredient\"><span class=\"wprm-recipe-ingredient-amount\">150</span>&#32;"
                + "<span class=\"wprm-recipe-ingredient-unit\">ml</span>&#32;<span class=\"wprm-recipe-ingredient-name\"><a href=\"#\">chicken</a> or vegetable stock</span></li>"
                + "</ul><ul class=\"wprm-recipe-instructions\">"
                + "<li class=\"wprm-recipe-instruction\"><div class=\"wprm-recipe-instruction-text\" style=\"margin\"><span>Boil the eggs for 6 minutes.</span></div></li>"
                + "<li class=\"wprm-recipe-instruction\"><div class=\"wprm-recipe-instruction-text\">Coat the eggs in the sauce.</div></li>"
                + "</ul></body></html>";
        Recipe r = WebRecipeParser.parse(html);
        assertEquals("Peanut Gochujang Chili Eggs", r.title);
        assertEquals(2, r.servings);
        assertEquals(3, r.ingredients.size());
        assertEquals("4 Eggs (at room temperature)", r.ingredients.get(0).display());
        assertEquals("150 ml Chicken or vegetable stock", r.ingredients.get(2).display());
        assertEquals(2, r.steps.size());
        assertEquals(10, RecipeTags.minutes(r.steps, r.caption));
        assertEquals(null, WebRecipeParser.parse("<html><body><p>No recipe here</p></body></html>"));
    }

    @Test
    public void ocrJoin() {
        String a = "chefanna\nCrispy Gnocchi\nIngredients:\n500 g gnocchi\n2 tbsp olive oil\n1.234 likes\n3h";
        String b = "2 tbsp olive oil\n100 g feta\nSteps:\n1. Fry the gnocchi.\nView all 45 comments\nAdd a comment";
        String joined = OcrText.join(Arrays.asList(a, b));
        assertEquals("chefanna\nCrispy Gnocchi\nIngredients:\n500 g gnocchi\n2 tbsp olive oil\n100 g feta\nSteps:\n1. Fry the gnocchi.", joined);
        Recipe r = RecipeParser.parse(joined);
        assertEquals(3, r.ingredients.size());
        assertEquals(1, r.steps.size());
    }

    @Test
    public void cookStepTimersAndIngredients() {
        List<CookSteps.StepTimer> t = CookSteps.timers("Boil the eggs for 6-7 minutes, then rest 30 seconds.");
        assertEquals(2, t.size());
        assertEquals(420, t.get(0).seconds);
        assertEquals(30, t.get(1).seconds);
        assertEquals(5400, CookSteps.timers("Im Ofen 1,5 Stunden backen").get(0).seconds);
        assertEquals(0, CookSteps.timers("Add 2 tbsp oil").size());

        Recipe de = RecipeParser.parse(DE);
        List<List<Integer>> per = CookSteps.ingredientsPerStep(de.steps, de.ingredients);
        assertEquals("[[], [2], [0, 1], [4]]", per.toString()); // Currypaste; Linsen + Kokosmilch; Salz
    }

    @Test
    public void ingredientsFromMethodOnly() {
        String caption = "Crispy bacon pasta\n1. Fry 12 ounces of bacon until crisp, about 8 minutes.\n"
                + "2. Cook 400 g spaghetti in salted water for 10 minutes.\n"
                + "3. Whisk 3 eggs with 50 g parmesan, then toss everything and make 4 thin ones.\n"
                + "4. Season with salt, black pepper and chili flakes.";
        Recipe r = RecipeParser.parse(caption);
        assertTrue(r.ingredientsDerived);
        List<String> names = new ArrayList<>();
        for (Ingredient i : r.ingredients) names.add(i.display());
        assertTrue(names.contains("12 oz Bacon"));
        assertTrue(names.contains("400 g Spaghetti"));
        assertTrue(names.contains("3 Eggs"));
        assertTrue(names.contains("50 g Parmesan"));
        assertTrue(names.contains("Salt"));
        assertTrue(names.contains("Chili flakes"));
        assertEquals(7, r.ingredients.size()); // + black pepper; no "8 minutes", no "4 thin ones"
    }

    @Test
    public void shareLinkRoundTrip() {
        Recipe r = RecipeParser.parse(EN);
        r.lang = "en";
        r.sourceUrl = "https://www.instagram.com/reel/AAA/";
        String url = ShareLink.url(null, r);
        assertTrue(url.startsWith("https://i-nazuma.github.io/RatChef/#r="));
        assertTrue(url.length() < 1500);
        Recipe back = ShareLink.decode("Schau mal: " + url + " 😋");
        assertEquals(r.title, back.title);
        assertEquals(r.servings, back.servings);
        assertEquals(r.sourceUrl, back.sourceUrl);
        assertEquals(r.ingredients.size(), back.ingredients.size());
        for (int k = 0; k < r.ingredients.size(); k++) assertEquals(r.ingredients.get(k).display(), back.ingredients.get(k).display());
        assertEquals(r.steps, back.steps);
        assertEquals(null, ShareLink.decode("https://example.com/#r=broken!!"));
    }

    @Test
    public void shoppingMerge() {
        List<Ingredient> l = new ArrayList<>();
        l.add(RecipeParser.parseIngredient("1 cup heavy cream"));
        l.add(RecipeParser.parseIngredient("100 ml heavy cream"));
        l.add(RecipeParser.parseIngredient("200 g flour"));
        l.add(RecipeParser.parseIngredient("800g flour"));
        l.add(RecipeParser.parseIngredient("2 tomatoes"));
        l.add(RecipeParser.parseIngredient("1 tomato"));
        l.add(RecipeParser.parseIngredient("water"));
        List<Ingredient> m = ShoppingMerger.merge(l);
        assertEquals(3, m.size());
        assertEquals("340 ml Heavy cream", m.get(0).display());
        assertEquals("1 kg Flour", m.get(1).display());
        assertEquals("3 Tomatoes", m.get(2).display());
    }

    @Test
    public void captionPlusCreatorComment() {
        // Split: ingredients in the caption, method in the creator's comment.
        String caption = "Crispy Gnocchi mit Pesto\nZutaten:\n500 g Gnocchi\n2 EL Olivenöl\n3 EL Pesto\n50 g Parmesan\nAnleitung in den Kommentaren 👇";
        assertTrue(PostText.pointsToComments(caption));
        assertTrue(PostText.needsComments(caption));
        String comment = "Anleitung:\n1. Öl in einer Pfanne erhitzen.\n2. Gnocchi 6-8 Minuten knusprig braten.\n3. Pesto unterrühren und mit Parmesan servieren.";
        String combined = PostText.combine(caption, java.util.Arrays.asList("so lecker 😍 danke!!", comment));
        assertTrue(combined.contains(PostText.MARKER));
        assertFalse(combined.contains("danke"));
        Recipe r = RecipeParser.parse(combined);
        assertEquals("Crispy Gnocchi mit Pesto", r.title);
        assertEquals(4, r.ingredients.size());
        assertEquals(3, r.steps.size());
        assertFalse(r.ingredientsDerived);
        for (String st : r.steps) assertFalse(st, st.contains("📌") || st.contains("Kommentar"));

        // Whole recipe in the comment; promo-only caption.
        String promo = "The best smash burger tacos 🌮🔥 Recipe in the comments!";
        assertTrue(PostText.needsComments(promo));
        String full = "Ingredients:\n500 g ground beef\n8 small tortillas\n4 slices cheddar\n\nSteps:\n1. Press beef thinly onto tortillas.\n2. Sear beef side down 3 minutes.\n3. Flip, add cheese, fold.";
        Recipe b = RecipeParser.parse(PostText.combine(promo, java.util.Collections.singletonList(full)));
        assertEquals(3, b.ingredients.size());
        assertEquals(3, b.steps.size());

        // A comment that only repeats the caption adds nothing; a complete caption needs no comments.
        String complete = "Ingredients:\n500 g ground beef\n8 small tortillas\n4 slices cheddar\nSteps:\n1. Press beef thinly onto tortillas.\n2. Sear beef side down 3 minutes.\n3. Flip, add cheese, fold.";
        assertFalse(PostText.needsComments(complete));
        assertEquals(complete, PostText.combine(complete, java.util.Collections.singletonList(full)));
        assertEquals(null, PostText.combine("", java.util.Collections.singletonList("nice")));

        // Comment screenshots: "Pinned" / "Author" labels go.
        assertEquals("1. Öl erhitzen.", OcrText.join(java.util.Arrays.asList("Pinned\nchefmaria\nAuthor\n1. Öl erhitzen.\nReply")).replace("chefmaria\n", ""));
    }
}
